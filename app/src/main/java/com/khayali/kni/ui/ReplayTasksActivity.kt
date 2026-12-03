package com.khayali.kni.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.khayali.kni.KniApplication
import com.khayali.kni.http.HttpRequestDraft
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ReplayTasksActivity : KniActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private val cancelled = AtomicBoolean(false)
    private lateinit var method: EditText
    private lateinit var url: EditText
    private lateinit var headers: EditText
    private lateinit var body: EditText
    private lateinit var count: EditText
    private lateinit var interval: EditText
    private lateinit var status: TextView
    private lateinit var startButton: android.widget.Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(DARK) }
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(22)) }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "toolbox"))
        setContentView(page)

        root.addView(text("REPLAY TASKS", 22f, GOLD, true))
        root.addView(text("Run a bounded series of HTTP/1.1 requests through KNI DNS and Host Override.", 12f, MUTED))
        method = field("GET", "Method")
        url = field("https://example.com/", "URL")
        headers = multiLine("Headers · one Name: Value per line")
        body = multiLine("UTF-8 body")
        count = field("3", "Request count · 1–50")
        interval = field("1000", "Interval in milliseconds · 0–60000")
        root.addView(method); root.addView(url); root.addView(headers); root.addView(body)
        root.addView(count); root.addView(interval)
        startButton = button("START REPLAY TASK") { startTask() }
        root.addView(startButton)
        root.addView(button("STOP TASK") { cancelled.set(true); setStatus("Stop requested…", MUTED) })
        status = text("Idle.", 12f, MUTED)
        root.addView(status)
    }

    private fun startTask() {
        val total = count.text.toString().trim().toIntOrNull()
        val delay = interval.text.toString().trim().toLongOrNull()
        if (total == null || total !in 1..50) return setStatus("Count must be between 1 and 50.", Color.RED)
        if (delay == null || delay !in 0L..60_000L) return setStatus("Interval must be between 0 and 60000 ms.", Color.RED)
        val draft = HttpRequestDraft(
            method = method.text.toString(),
            url = url.text.toString(),
            headers = headers.text.toString(),
            body = body.text.toString(),
        )
        cancelled.set(false)
        startButton.isEnabled = false
        setStatus("Starting " + total + " requests…", GOLD)
        executor.execute {
            var success = 0
            var failure = 0
            val log = StringBuilder()
            for (index in 1..total) {
                if (cancelled.get() || Thread.currentThread().isInterrupted) break
                val result = runCatching {
                    (application as KniApplication).httpRequestEngine.execute(draft)
                }
                result.onSuccess { item ->
                    if (item.success) success++ else failure++
                    log.append("#").append(index).append(" · ")
                        .append(if (item.success) "HTTP " + (item.statusCode ?: "?") else "FAILED")
                        .append(" · ").append(item.connectedIp ?: "no IP")
                        .append(" · ").append(item.durationMs).append(" ms")
                        .append(" · Traffic ").append(item.trafficId ?: "-").append('\n')
                    item.error?.let { log.append("  ").append(it).append('\n') }
                }.onFailure {
                    failure++
                    log.append("#").append(index).append(" · ERROR · ")
                        .append(it.message ?: it.javaClass.simpleName).append('\n')
                }
                runOnUiThread { setStatus("Completed " + index + "/" + total + " · Success " + success + " · Failed " + failure, GOLD) }
                if (index < total && delay > 0L && !cancelled.get()) {
                    try { Thread.sleep(delay) } catch (_: InterruptedException) { break }
                }
            }
            val finalStatus = "Finished · Success " + success + " · Failed " + failure +
                if (cancelled.get()) " · Cancelled" else ""
            runOnUiThread {
                startButton.isEnabled = true
                setStatus(finalStatus + "\n\n" + log.toString(), if (failure == 0) GREEN else WARNING)
            }
        }
    }

    private fun setStatus(value: String, color: Int) {
        runOnUiThread {
            status.text = KniText.tr(this@ReplayTasksActivity, value)
            status.setTextColor(color)
        }
    }

    override fun onDestroy() {
        cancelled.set(true)
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun field(value: String, hint: String) = EditText(this).apply {
        setText(value); this.hint = KniText.tr(this@ReplayTasksActivity, hint); setTextColor(WHITE); setHintTextColor(MUTED); textSize = 13f
        setSingleLine(true); setPadding(dp(12), dp(8), dp(12), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(CARD); cornerRadius = dp(8).toFloat(); setStroke(dp(1), EDGE)
        }
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }
    }

    private fun multiLine(hint: String) = EditText(this).apply {
        this.hint = KniText.tr(this@ReplayTasksActivity, hint); setTextColor(WHITE); setHintTextColor(MUTED); textSize = 13f
        minLines = 2; maxLines = 6; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(CARD); cornerRadius = dp(8).toFloat(); setStroke(dp(1), EDGE)
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
    }

    private fun button(label: String, action: () -> Unit) = android.widget.Button(this).apply {
        text = KniText.tr(this@ReplayTasksActivity, label); isAllCaps = false; setTextColor(Color.BLACK); setBackgroundColor(GOLD); setOnClickListener { action() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply { text = KniText.tr(this@ReplayTasksActivity, value); textSize = size; setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val DARK = 0xFF101010.toInt()
        private const val CARD = 0xFF1B1B1B.toInt()
        private const val EDGE = 0xFF353535.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
        private const val GREEN = 0xFF69C58A.toInt()
        private const val WARNING = 0xFFFFB74D.toInt()
    }
}
