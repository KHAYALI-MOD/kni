package com.khayali.kni.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.khayali.kni.KniApplication
import com.khayali.kni.BuildConfig
import com.khayali.kni.export.HarExporter
import com.khayali.kni.db.TrafficEntity
import com.khayali.kni.http.HttpRequestDraft
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

class TrafficDetailActivity : KniActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var record: TrafficEntity? = null
    private lateinit var content: LinearLayout
    private lateinit var tabBar: LinearLayout
    private var activeTab = "SUMMARY"
    private var detailMode = "RAW"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        buildShell()
        val id = intent.getLongExtra(EXTRA_TRAFFIC_ID, -1L)
        if (id <= 0L) {
            showMessage("Missing traffic record ID.")
            return
        }
        worker.execute {
            val result = runCatching { (application as KniApplication).database.trafficDao().byId(id) }
            runOnUiThread {
                result.onSuccess { item ->
                    if (item == null) showMessage("Traffic record no longer exists.")
                    else {
                        record = item
                        render()
                    }
                }.onFailure { showMessage(it.message ?: "Could not read traffic record") }
            }
        }
    }

    private fun buildShell() {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(DARK) }
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(22))
        }
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "requests"))
        setContentView(page)
        tabBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    }

    private fun render() {
        val item = record ?: return
        content.removeAllViews()
        content.addView(text(item.method + "  " + item.url, 16f, GOLD, true))
        content.addView(text("Traffic #" + item.id + " · " + item.protocol, 11f, MUTED))
        val actions = row()
        actions.addView(button(if (item.favorite) "★ FAVORITE" else "☆ FAVORITE") { toggleFavorite() }, weighted())
        actions.addView(button("COPY") { showCopyMenu() }, weighted())
        actions.addView(button("SAVE") { exportDetails() }, weighted())
        content.addView(actions)
        content.addView(button("EXPORT REDACTED HAR") { exportHar() })
        val requestActions = row()
        if (canRepeat(item)) {
            requestActions.addView(button("REPEAT") { repeatRequest() }, weighted())
            requestActions.addView(button("REQUEST EDITING") { openEditor() }, weighted())
        }
        content.addView(requestActions)

        tabBar.removeAllViews()
        val detailTabs = mutableListOf("SUMMARY", "REQUEST", "RESPONSE", "COOKIES")
        if (!item.webSocketDataJson.isNullOrBlank()) detailTabs += "WEBSOCKET"
        detailTabs += "TLS / CERT"
        detailTabs.forEach { name ->
            val button = TextView(this).apply {
                text = KniText.tr(this@TrafficDetailActivity, name)
                textSize = 10f
                gravity = android.view.Gravity.CENTER
                setTextColor(if (activeTab == name) GOLD else MUTED)
                setPadding(dp(7), dp(12), dp(7), dp(12))
                setOnClickListener {
                    activeTab = name
                    render()
                }
            }
            tabBar.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }
        content.addView(tabBar)
        content.addView(divider())
        when (activeTab) {
            "SUMMARY" -> showSummary(item)
            "REQUEST" -> showHttpPart(item, true)
            "RESPONSE" -> showHttpPart(item, false)
            "COOKIES" -> showCookies(item)
            "WEBSOCKET" -> showWebSocket(item)
            "TLS / CERT" -> showTls(item)
        }
    }

    private fun showSummary(item: TrafficEntity) {
        val rows = listOf(
            "Status code" to (item.statusCode?.toString() ?: "—"),
            "Protocol" to item.protocol,
            "Method" to item.method,
            "Duration" to (item.durationMs.toString() + " ms"),
            "Request size" to (item.bytesUploaded.toString() + " bytes"),
            "Response size" to (item.bytesDownloaded.toString() + " bytes"),
            "Remote address" to (item.connectedIp ?: "not available"),
            "Remote port" to item.port.toString(),
            "Resolution source" to (item.resolutionSource ?: "not available"),
            "Request time" to java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.createdAt)),
            "Host" to item.hostname,
            "URL" to item.url,
        )
        rows.forEach { (label, value) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(4), dp(10), dp(4), dp(10))
            }
            row.addView(text(label, 12f, MUTED), LinearLayout.LayoutParams(0, -2, 0.42f))
            row.addView(text(value, 12f, WHITE), LinearLayout.LayoutParams(0, -2, 0.58f))
            content.addView(row)
            content.addView(divider())
        }
        item.error?.let {
            content.addView(text("ERROR", 11f, WARNING, true))
            content.addView(text(it, 12f, WHITE))
        }
        content.addView(text("QUERY PARAMETERS", 12f, GOLD, true))
        content.addView(text(queryParameters(item.url), 12f, WHITE))
        content.addView(text("Request / Response body previews are bounded. A truncated preview is not the complete payload.", 11f, MUTED))
    }

    private fun showHttpPart(item: TrafficEntity, request: Boolean) {
        val headers = if (request) item.requestHeaders else item.responseHeaders
        val body = if (request) item.requestBodyPreview else item.responseBodyPreview
        val truncated = if (request) item.requestBodyTruncated else item.responseBodyTruncated
        val row = row()
        listOf("RAW", "HEADERS", "BODY", "HEX", "JSON").forEach { mode ->
            row.addView(
                TextView(this).apply {
                    text = mode
                    textSize = 10f
                    gravity = android.view.Gravity.CENTER
                    setTextColor(if (detailMode == mode) GOLD else MUTED)
                    setPadding(dp(8), dp(9), dp(8), dp(9))
                    setOnClickListener {
                        detailMode = mode
                        render()
                    }
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
        }
        content.addView(row)
        val opaqueTunnel = item.method.equals("CONNECT", ignoreCase = true)
        val rendered = when (detailMode) {
            "HEADERS" -> headers.ifBlank { "(no captured headers)" }
            "BODY" -> if (opaqueTunnel) opaqueTunnelDescription(body, truncated) else bodyText(body, truncated)
            "HEX" -> hex(body)
            "JSON" -> if (opaqueTunnel) "CONNECT is an opaque tunnel, not a captured HTTP JSON body. Inspect the bytes in HEX." else formatJsonBody(body)
            else -> headers + "\n\n" + if (opaqueTunnel) opaqueTunnelDescription(body, truncated) else bodyText(body, truncated)
        }
        val bodyView = text(rendered, 12f, WHITE).apply {
            setPadding(dp(6), dp(10), dp(6), dp(10))
            setTextIsSelectable(true)
        }
        content.addView(bodyView)
        content.addView(button("COPY " + detailMode) { copy(rendered, "KNI " + detailMode) })
    }

    private fun showCookies(item: TrafficEntity) {
        val lines = (item.requestHeaders + "\n" + item.responseHeaders).lineSequence()
            .map { it.trimEnd('\r') }
            .filter { it.substringBefore(':').trim().equals("cookie", true) ||
                it.substringBefore(':').trim().equals("set-cookie", true) }
            .toList()
        content.addView(text("REQUEST / RESPONSE COOKIES", 12f, GOLD, true))
        content.addView(text(if (lines.isEmpty()) "No Cookie or Set-Cookie header was captured." else lines.joinToString("\n\n"), 12f, WHITE).apply {
            setTextIsSelectable(true)
        })
    }

    private fun showWebSocket(item: TrafficEntity) {
        val raw = item.webSocketDataJson ?: return
        val capture = runCatching { JSONObject(raw) }.getOrElse {
            content.addView(text(KniText.tr(this, "Stored WebSocket capture could not be decoded") + ": " + (it.message ?: ""), 12f, WARNING))
            content.addView(button("COPY RAW DATA") { copy(raw, "WebSocket capture JSON") })
            return
        }
        val status = capture.optString("status", "UNKNOWN")
        content.addView(text(KniText.tr(this, "Capture status") + ": " + KniText.tr(this, status), 12f, GOLD, true))
        content.addView(text(
            KniText.tr(this, "Frames shown here were parsed from bytes captured after a successful cleartext WebSocket Upgrade. WSS frames remain encrypted inside TLS CONNECT and are not decoded by this parser."),
            11f, MUTED,
        ))

        val messages = capture.optJSONArray("messages") ?: JSONArray()
        content.addView(text(KniText.tr(this, "MESSAGES") + " (" + messages.length() + ")", 12f, GOLD, true))
        for (index in 0 until messages.length()) {
            val message = messages.optJSONObject(index) ?: continue
            val direction = message.optString("direction")
            val opcode = message.optString("opcodeName")
            val textValue = message.optString("text").takeUnless { message.isNull("text") }
            val base64 = message.optString("base64").takeUnless { message.isNull("base64") }
            val preview = textValue ?: base64?.let { KniText.tr(this, "Base64") + ": " + it } ?: KniText.tr(this, "(no payload preview)")
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_LOCALE
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(DARK)
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), EDGE)
                }
            }
            card.addView(text(
                "#${index + 1} · ${KniText.tr(this@TrafficDetailActivity, direction)} · ${KniText.tr(this@TrafficDetailActivity, opcode)}",
                11f, GOLD, true,
            ))
            if (message.optBoolean("fragmented")) card.addView(text(KniText.tr(this, "Fragmented message reassembled"), 10f, MUTED))
            if (message.optBoolean("compressed")) card.addView(text(KniText.tr(this, "RSV1 set: payload is compressed; it is not inflated by this parser."), 10f, WARNING))
            if (message.optBoolean("truncated")) card.addView(text(KniText.tr(this, "Payload preview is truncated."), 10f, WARNING))
            card.addView(text(preview, 12f, WHITE).apply { setTextIsSelectable(true) })
            message.optString("hex").takeIf { it.isNotBlank() }?.let {
                card.addView(text("HEX: " + it, 10f, MUTED).apply { setTextIsSelectable(true) })
            }
            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }

        val frames = capture.optJSONArray("frames") ?: JSONArray()
        content.addView(text(KniText.tr(this, "FRAMES") + " (" + frames.length() + ")", 12f, GOLD, true))
        for (index in 0 until frames.length()) {
            val frame = frames.optJSONObject(index) ?: continue
            val heading = "#${index + 1} · ${KniText.tr(this@TrafficDetailActivity, frame.optString("direction"))} · ${KniText.tr(this@TrafficDetailActivity, frame.optString("opcodeName"))}"
            val details = buildString {
                append("FIN=").append(frame.optBoolean("fin"))
                append(" · MASK=").append(frame.optBoolean("masked"))
                append(" · RSV1=").append(frame.optBoolean("rsv1"))
                append(" · Length=").append(frame.optLong("payloadLength"))
                append(" · Complete=").append(frame.optBoolean("complete"))
                val warning = frame.optString("warning")
                if (warning.isNotBlank() && warning != "null") append("\n").append(warning)
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(DARK)
                    cornerRadius = dp(7).toFloat()
                    setStroke(dp(1), EDGE)
                }
            }
            card.addView(text(heading, 11f, GOLD, true))
            card.addView(text(details, 10f, MUTED))
            val preview = frame.optString("payloadPreview")
            if (preview.isNotBlank()) card.addView(text(preview, 10f, WHITE).apply { setTextIsSelectable(true) })
            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }

        val warnings = capture.optJSONArray("warnings") ?: JSONArray()
        if (warnings.length() > 0) {
            content.addView(text(KniText.tr(this, "PARSER NOTES"), 11f, WARNING, true))
            for (index in 0 until warnings.length()) {
                content.addView(text("• " + KniText.tr(this, warnings.optString(index)), 10f, MUTED))
            }
        }
        content.addView(button(KniText.tr(this, "COPY RAW WEBSOCKET JSON")) { copy(raw, "WebSocket capture JSON") })
    }

    private fun showTls(item: TrafficEntity) {
        content.addView(text("TLS / SERVER CERTIFICATE", 13f, GOLD, true))
        content.addView(text("TLS ClientHello metadata", 12f, GOLD, true))
        val status = item.tlsHandshakeStatus
            ?.takeIf { it.isNotBlank() }
            ?: "NO_CLIENT_HELLO_CAPTURED"
        val rows = listOf(
            "ClientHello parse status" to status,
            "Offered TLS versions" to (item.tlsVersion ?: "Not available in captured data"),
            "Server Name (SNI)" to (item.tlsSni ?: "Not visible (absent, ECH, non-TLS, or incomplete capture)"),
            "ALPN protocols" to (item.tlsAlpn ?: "Not offered or not visible"),
            "Cipher suites offered" to (item.tlsCipherSuites ?: "Not available"),
            "Peer Certificate" to "Not captured by the current opaque CONNECT parser",
        )
        rows.forEach { (label, value) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LOCALE
                setPadding(dp(4), dp(8), dp(4), dp(8))
            }
            row.addView(text(label, 11f, MUTED), LinearLayout.LayoutParams(0, -2, 0.42f))
            row.addView(text(value, 11f, WHITE), LinearLayout.LayoutParams(0, -2, 0.58f))
            content.addView(row)
            content.addView(divider())
        }
        content.addView(text(
            "These values are observed from the ClientHello bytes sent by the client. This is TLS metadata inspection only: it does not decrypt HTTPS, obtain a server certificate, or bypass certificate pinning. TLS 1.3 encrypts most handshake messages after ServerHello.",
            11f, MUTED,
        ))
    }

    private fun opaqueTunnelDescription(bytes: ByteArray?, truncated: Boolean): String {
        val captured = bytes?.size ?: 0
        return buildString {
            append(KniText.tr(this@TrafficDetailActivity, "Opaque CONNECT tunnel preview"))
                .append(": ").append(captured).append(" ")
                .append(KniText.tr(this@TrafficDetailActivity, "captured bytes")).append(".\n")
            append(KniText.tr(this@TrafficDetailActivity,
                "These are encrypted or opaque tunnel bytes, not an HTTP request/response body."))
            append(" ")
            append(KniText.tr(this@TrafficDetailActivity,
                "Use HEX to inspect this preview; TLS ClientHello metadata is available in the TLS tab."))
            if (truncated) append("\n\n").append(KniText.tr(this@TrafficDetailActivity,
                "Preview truncated; total tunnel traffic is larger."))
        }
    }

    private fun queryParameters(url: String): String {
        return runCatching {
            val query = URI(url).rawQuery ?: return "No query string"
            query.split('&').filter { it.isNotEmpty() }.joinToString("\n") { pair ->
                val parts = pair.split('=', limit = 2)
                URLDecoder.decode(parts[0], "UTF-8") + " = " +
                    URLDecoder.decode(parts.getOrElse(1) { "" }, "UTF-8")
            }
        }.getOrElse { "Could not parse query: " + (it.message ?: "invalid URL") }
    }

    private fun bodyText(bytes: ByteArray?, truncated: Boolean): String {
        if (bytes == null || bytes.isEmpty()) return "(no captured body preview)"
        val value = String(bytes, StandardCharsets.UTF_8)
        return value + if (truncated) "\n\n[Preview truncated · not complete body]" else ""
    }

    private fun hex(bytes: ByteArray?): String {
        if (bytes == null || bytes.isEmpty()) return "(no captured body preview)"
        return bytes.joinToString(" ") { "%02X".format(it) }
    }

    private fun formatJsonBody(bytes: ByteArray?): String {
        if (bytes == null || bytes.isEmpty()) return "(no captured body preview)"
        val value = String(bytes, StandardCharsets.UTF_8)
        return runCatching {
            when (val parsed = JSONTokener(value).nextValue()) {
                is JSONObject -> parsed.toString(2)
                is JSONArray -> parsed.toString(2)
                else -> throw IllegalArgumentException("not JSON object/array")
            }
        }.getOrElse { "Body is not valid JSON.\n\n" + value }
    }

    private fun canRepeat(item: TrafficEntity): Boolean {
        if (item.method.equals("CONNECT", true)) return false
        if (item.protocol != "HTTP/1.0" && item.protocol != "HTTP/1.1") return false
        if (!item.url.startsWith("http://", true) && !item.url.startsWith("https://", true)) return false
        if (item.requestBodyTruncated) return false
        val headers = item.requestHeaders.lowercase()
        return !headers.contains("transfer-encoding: chunked") &&
            !headers.contains("upgrade:") &&
            !headers.contains("connection: upgrade")
    }

    private fun repeatRequest() {
        val item = record ?: return
        val headers = item.requestHeaders.lineSequence().drop(1)
            .filter { it.contains(':') }
            .filterNot {
                val name = it.substringBefore(':').trim().lowercase()
                name in setOf("host", "content-length", "transfer-encoding", "connection", "proxy-connection", "proxy-authorization", "keep-alive", "expect", "upgrade", "te", "trailer")
            }
            .joinToString("\n")
        val draft = HttpRequestDraft(
            method = item.method,
            url = item.url,
            headers = headers,
            body = item.requestBodyPreview?.let { String(it, StandardCharsets.UTF_8) }.orEmpty(),
        )
        worker.execute {
            val result = runCatching { (application as KniApplication).httpRequestEngine.execute(draft) }
            runOnUiThread {
                result.onSuccess {
                    Toast.makeText(this, if (it.success) "Repeat sent · HTTP " + (it.statusCode ?: "") else "Repeat failed · " + it.error, Toast.LENGTH_LONG).show()
                }.onFailure { Toast.makeText(this, it.message ?: "Repeat failed", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun openEditor() {
        val item = record ?: return
        val headers = item.requestHeaders.lineSequence().drop(1)
            .filter { it.contains(':') }
            .filterNot {
                it.substringBefore(':').trim().lowercase() in
                    setOf("host", "content-length", "transfer-encoding", "connection", "proxy-connection", "proxy-authorization", "keep-alive", "expect", "upgrade", "te", "trailer")
            }.joinToString("\n")
        startActivity(Intent(this, RequestComposerActivity::class.java).apply {
            putExtra(RequestComposerActivity.EXTRA_METHOD, item.method)
            putExtra(RequestComposerActivity.EXTRA_URL, item.url)
            putExtra(RequestComposerActivity.EXTRA_HEADERS, headers)
            putExtra(RequestComposerActivity.EXTRA_BODY, item.requestBodyPreview?.let { String(it, StandardCharsets.UTF_8) }.orEmpty())
            putExtra(RequestComposerActivity.EXTRA_BODY_TRUNCATED, item.requestBodyTruncated)
        })
    }

    private fun toggleFavorite() {
        val item = record ?: return
        worker.execute {
            (application as KniApplication).database.trafficDao().setFavorite(item.id, !item.favorite)
            val refreshed = (application as KniApplication).database.trafficDao().byId(item.id)
            runOnUiThread { if (refreshed != null) { record = refreshed; render() } }
        }
    }

    private fun showCopyMenu() {
        val item = record ?: return
        AlertDialog.Builder(this)
            .setTitle("Copy traffic data")
            .setItems(arrayOf("URL", "Request headers", "Response headers", "Request body preview", "Response body preview", "Metadata")) { _, which ->
                val (label, value) = when (which) {
                    0 -> "URL" to item.url
                    1 -> "Request headers" to item.requestHeaders
                    2 -> "Response headers" to item.responseHeaders
                    3 -> "Request body" to bodyText(item.requestBodyPreview, item.requestBodyTruncated)
                    4 -> "Response body" to bodyText(item.responseBodyPreview, item.responseBodyTruncated)
                    else -> "Metadata" to ("Host: " + item.hostname + "\nIP: " + item.connectedIp + "\nStatus: " + item.statusCode + "\nProtocol: " + item.protocol)
                }
                copy(value, label)
            }
            .show()
    }

    private fun copy(value: String, label: String) {
        if (value.isBlank()) return
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, label + " copied", Toast.LENGTH_SHORT).show()
    }

    private fun exportHar() {
        val item = record ?: return
        val har = HarExporter.exportSingleEntry(item, BuildConfig.VERSION_NAME)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "KNI-traffic-" + item.id + ".har")
        }
        pendingExport = har
        startActivityForResult(intent, REQUEST_EXPORT)
    }

    private fun exportDetails() {
        val item = record ?: return
        val text = "URL: " + item.url + "\n\n--- REQUEST ---\n" + item.requestHeaders + "\n" +
            bodyText(item.requestBodyPreview, item.requestBodyTruncated) +
            "\n\n--- RESPONSE ---\n" + item.responseHeaders + "\n" +
            bodyText(item.responseBodyPreview, item.responseBodyTruncated)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, "KNI-traffic-" + item.id + ".txt")
        }
        pendingExport = text
        startActivityForResult(intent, REQUEST_EXPORT)
    }

    @Deprecated("Uses Android document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_EXPORT || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            contentResolver.openOutputStream(uri)?.use { it.write(pendingExport.toByteArray(StandardCharsets.UTF_8)) }
                ?: throw java.io.IOException("Could not open export destination")
        }.onFailure { Toast.makeText(this, it.message ?: "Export failed", Toast.LENGTH_LONG).show() }
    }

    private fun showMessage(value: String) {
        content.removeAllViews()
        content.addView(text(value, 14f, WHITE))
    }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun weighted() = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(5) }
    private fun button(value: String, action: () -> Unit) = android.widget.Button(this).apply {
        text = KniText.tr(this@TrafficDetailActivity, value); isAllCaps = false; setTextColor(Color.BLACK); setBackgroundColor(GOLD); textSize = 10f
        setOnClickListener { action() }
    }
    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply { text = KniText.tr(this@TrafficDetailActivity, value); textSize = size; setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private fun divider() = View(this).apply {
        setBackgroundColor(EDGE)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(4); bottomMargin = dp(4) }
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TRAFFIC_ID = "traffic_id"
        private const val REQUEST_EXPORT = 7_601
        private const val DARK = 0xFF101010.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
        private const val WARNING = 0xFFFFB74D.toInt()
        private const val EDGE = 0xFF353535.toInt()
        private var pendingExport: String = ""
    }
}
