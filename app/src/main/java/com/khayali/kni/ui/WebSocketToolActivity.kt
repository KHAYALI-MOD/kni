package com.khayali.kni.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

class WebSocketToolActivity : KniActivity() {
    private lateinit var urlInput: EditText
    private lateinit var messageInput: EditText
    private lateinit var logView: TextView
    private lateinit var proxyCheck: CheckBox
    @Volatile private var socket: WebSocket? = null
    private var client: OkHttpClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(DARK) }
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(20)) }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "toolbox"))
        setContentView(page)

        root.addView(text("WEBSOCKET CLIENT", 22f, GOLD, true))
        root.addView(text("Manual ws:// and wss:// test client. WSS certificate checks remain enabled.", 12f, MUTED))
        urlInput = field("wss://echo.websocket.events", "WebSocket URL")
        root.addView(urlInput)
        proxyCheck = CheckBox(this).apply {
            text = "Route handshake through KNI HTTP proxy (127.0.0.1:8080)"
            setTextColor(WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(GOLD)
            isChecked = true
        }
        root.addView(proxyCheck)
        val connection = row()
        connection.addView(button("CONNECT") { connect() }, weight())
        connection.addView(button("DISCONNECT") { disconnect() }, weight())
        root.addView(connection)
        messageInput = field("", "Text message")
        messageInput.minLines = 2
        messageInput.maxLines = 4
        root.addView(messageInput)
        val send = row()
        send.addView(button("SEND TEXT") { sendText() }, weight())
        send.addView(button("SEND BASE64 BINARY") { sendBinary() }, weight())
        root.addView(send)
        root.addView(button("CLEAR LOG") { logView.text = "" })
        logView = text("Not connected.", 12f, WHITE)
        logView.setPadding(dp(10), dp(10), dp(10), dp(10))
        root.addView(logView)
    }

    private fun connect() {
        val endpoint = urlInput.text.toString().trim()
        if (!endpoint.startsWith("ws://", true) && !endpoint.startsWith("wss://", true)) {
            appendLog("ERROR: URL must start with ws:// or wss://")
            return
        }
        disconnect()
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
        if (proxyCheck.isChecked) {
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 8080)))
        }
        val activeClient = builder.build()
        client = activeClient
        val request = Request.Builder().url(endpoint).build()
        appendLog("CONNECTING " + endpoint + if (proxyCheck.isChecked) " via KNI proxy" else " directly")
        socket = activeClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                appendLog("OPEN · HTTP " + response.code + " · " + response.message)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                appendLog("← TEXT [" + text.length + " chars]\n" + text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                appendLog("← BINARY [" + bytes.size + " bytes]\nBase64: " + bytes.base64())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                appendLog("CLOSING · " + code + " · " + reason)
                webSocket.close(code, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                appendLog("CLOSED · " + code + " · " + reason)
                socket = null
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                appendLog("FAILURE · " + (t.message ?: t.javaClass.simpleName) +
                    (response?.let { " · HTTP " + it.code } ?: ""))
                socket = null
            }
        })
    }

    private fun sendText() {
        val active = socket ?: return appendLog("ERROR: not connected")
        val value = messageInput.text.toString()
        if (!active.send(value)) appendLog("SEND FAILED")
        else appendLog("→ TEXT [" + value.length + " chars]")
    }

    private fun sendBinary() {
        val active = socket ?: return appendLog("ERROR: not connected")
        val encoded = messageInput.text.toString().trim()
        val bytes = runCatching { encoded.decodeBase64() }.getOrNull()
            ?: return appendLog("ERROR: input is not valid Base64")
        if (!active.send(bytes)) appendLog("SEND FAILED")
        else appendLog("→ BINARY [" + bytes.size + " bytes]")
    }

    private fun disconnect() {
        socket?.close(1000, "KNI client disconnect")
        socket = null
        client?.dispatcher?.executorService?.shutdown()
        client?.connectionPool?.evictAll()
        client = null
    }

    private fun appendLog(message: String) {
        runOnUiThread {
            val combined = logView.text.toString() + "\n\n" + message
            logView.text = if (combined.length > 50_000) combined.takeLast(50_000) else combined
        }
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun field(value: String, hint: String) = EditText(this).apply {
        setText(value); this.hint = KniText.tr(this@WebSocketToolActivity, hint); setTextColor(WHITE); setHintTextColor(MUTED); textSize = 13f
        setSingleLine(true); setPadding(dp(12), dp(8), dp(12), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(CARD); cornerRadius = dp(8).toFloat(); setStroke(dp(1), EDGE)
        }
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply { text = KniText.tr(this@WebSocketToolActivity, value); textSize = size; setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private fun button(value: String, action: () -> Unit) = android.widget.Button(this).apply {
        text = KniText.tr(this@WebSocketToolActivity, value); isAllCaps = false; setTextColor(Color.BLACK); setBackgroundColor(GOLD)
        setOnClickListener { action() }
    }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun weight() = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val DARK = 0xFF101010.toInt()
        private const val CARD = 0xFF1B1B1B.toInt()
        private const val EDGE = 0xFF353535.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
    }
}
