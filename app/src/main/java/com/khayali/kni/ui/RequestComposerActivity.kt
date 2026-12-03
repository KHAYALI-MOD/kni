package com.khayali.kni.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.khayali.kni.KniApplication
import com.khayali.kni.http.HttpRequestDraft
import com.khayali.kni.http.HttpRequestResult
import java.util.concurrent.Executors

class RequestComposerActivity : KniActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var methodInput: EditText
    private lateinit var urlInput: EditText
    private lateinit var headersInput: EditText
    private lateinit var bodyInput: EditText
    private lateinit var statusText: TextView
    private lateinit var executeButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        buildUi()
        populateFromIntent()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply { setBackgroundColor(DARK) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(28))
        }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(text("⚜  KNI HTTP REQUEST COMPOSER", 21f, GOLD, true))
        root.addView(text(
            "Requests use KNI Host Override and DNS. HTTPS verifies the real server certificate and preserves the original hostname for SNI. This is not TLS MITM.",
            12f,
            MUTED,
        ))
        methodInput = field("GET", "HTTP Method", singleLine = true)
        urlInput = field("https://example.com/path", "Request URL", singleLine = true)
        headersInput = field("", "Headers · one Name: Value per line", singleLine = false)
        bodyInput = field("", "UTF-8 Request Body", singleLine = false)
        root.addView(methodInput)
        root.addView(urlInput)
        root.addView(headersInput)
        root.addView(bodyInput)

        statusText = text("Ready · HTTP/1.1 · maximum body 1 MiB", 13f, MUTED)
        root.addView(statusText)
        executeButton = button("SEND REQUEST") { executeRequest() }
        root.addView(executeButton)
    }

    private fun populateFromIntent() {
        methodInput.setText(intent.getStringExtra(EXTRA_METHOD) ?: "GET")
        urlInput.setText(intent.getStringExtra(EXTRA_URL).orEmpty())
        headersInput.setText(intent.getStringExtra(EXTRA_HEADERS).orEmpty())
        bodyInput.setText(intent.getStringExtra(EXTRA_BODY).orEmpty())
        if (intent.getBooleanExtra(EXTRA_BODY_TRUNCATED, false)) {
            statusText.text = "WARNING: the stored request body was truncated. Only the visible preview will be sent."
            statusText.setTextColor(WARNING)
        }
    }

    private fun executeRequest() {
        val draft = try {
            HttpRequestDraft(
                method = expandEnvironment(methodInput.text.toString()),
                url = expandEnvironment(urlInput.text.toString()),
                headers = expandEnvironment(headersInput.text.toString()),
                body = expandEnvironment(bodyInput.text.toString()),
            )
        } catch (error: Exception) {
            statusText.text = error.message ?: "Environment variable expansion failed"
            statusText.setTextColor(Color.RED)
            return
        }
        executeButton.isEnabled = false
        statusText.text = "Resolving destination through KNI Host Override / DNS…"
        statusText.setTextColor(GOLD)
        worker.execute {
            val result = runCatching {
                (application as KniApplication).httpRequestEngine.execute(draft)
            }
            runOnUiThread {
                executeButton.isEnabled = true
                result.onSuccess(::showResult).onFailure { error ->
                    statusText.text = error.message ?: error.javaClass.simpleName
                    statusText.setTextColor(Color.RED)
                }
            }
        }
    }

    private fun expandEnvironment(source: String): String {
        val values = getSharedPreferences("kni_environment_variables", MODE_PRIVATE).all
            .mapNotNull { (key, value) -> (value as? String)?.let { key to it } }
            .toMap()
        val token = Regex("""\{\{([A-Za-z_][A-Za-z0-9_]*)}}""")
        return token.replace(source) { match ->
            val name = match.groupValues[1]
            values[name] ?: throw IllegalArgumentException("Undefined environment variable: $name")
        }
    }

    private fun showResult(result: HttpRequestResult) {
        statusText.text = buildString {
            append(if (result.success) "REQUEST COMPLETED" else "REQUEST FAILED")
            result.statusCode?.let { append(" · HTTP ").append(it) }
            append("\nConnected IP: ").append(result.connectedIp ?: "not connected")
            append("\nResolution: ").append(result.resolutionSource ?: "not resolved")
            append("\nUploaded: ").append(result.bytesUploaded).append(" bytes")
            append("\nDownloaded: ").append(result.bytesDownloaded).append(" bytes")
            append("\nDuration: ").append(result.durationMs).append(" ms")
            result.trafficId?.let { append("\nSaved Traffic ID: ").append(it) }
            result.error?.let { append("\nError: ").append(it) }
        }
        statusText.setTextColor(if (result.success) GREEN else Color.RED)
    }

    private fun field(value: String, hintText: String, singleLine: Boolean): EditText =
        EditText(this).apply {
            setText(value)
            hint = KniText.tr(this@RequestComposerActivity, hintText)
            setHintTextColor(MUTED)
            setTextColor(WHITE)
            textSize = 14f
            isSingleLine = singleLine
            if (!singleLine) {
                minLines = 3
                maxLines = 8
                gravity = Gravity.TOP or Gravity.START
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(32, 32, 32))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(72, 72, 72))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                if (singleLine) dp(48) else LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }
        }

    private fun button(value: String, action: () -> Unit): Button = Button(this).apply {
        text = KniText.tr(this@RequestComposerActivity, value)
        setTextColor(Color.BLACK)
        setBackgroundColor(GOLD)
        textSize = 12f
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = KniText.tr(this@RequestComposerActivity, value)
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_METHOD = "method"
        const val EXTRA_URL = "url"
        const val EXTRA_HEADERS = "headers"
        const val EXTRA_BODY = "body"
        const val EXTRA_BODY_TRUNCATED = "body_truncated"

        private const val DARK = 0xFF101010.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
        private const val GREEN = 0xFF69C58A.toInt()
        private const val WARNING = 0xFFFFB74D.toInt()
    }
}
