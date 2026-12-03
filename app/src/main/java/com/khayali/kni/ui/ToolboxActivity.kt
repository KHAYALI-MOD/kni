package com.khayali.kni.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class ToolboxActivity : KniActivity() {
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(DARK)
        }
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(22))
        }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "toolbox"))
        setContentView(page)
        buildUi()
    }

    private fun buildUi() {
        root.addView(text("⚜  TOOLBOX", 24f, GOLD, true))
        root.addView(text("Local utilities and protocol test clients", 13f, MUTED))
        root.addView(spacer(18))

        section("REQUEST")
        tile("HTTP", "Compose and send HTTP/1.1 through KNI DNS and Host Override") {
            startActivity(Intent(this, RequestComposerActivity::class.java))
        }
        tile("WebSocket", "Connect to ws:// or wss://, send frames and inspect received messages") {
            startActivity(Intent(this, WebSocketToolActivity::class.java))
        }
        tile("JavaScript", "Run a local JavaScript snippet in an isolated WebView page") {
            openUtility("script")
        }
        tile("Replay Tasks", "Repeat a composed HTTP request with a bounded count and interval") {
            startActivity(Intent(this, ReplayTasksActivity::class.java))
        }

        section("VIEW")
        tile("JSON / XML", "Format, validate and inspect structured text") { openUtility("view") }
        tile("Text Diff", "Compare two text blocks line by line") { openUtility("diff") }
        tile("Text Editor", "Edit, transform and copy text without changing captured traffic") { openUtility("text") }

        section("ENCODE")
        tile("URL / Base64 / Unicode", "Encode and decode common text representations") { openUtility("encode") }
        tile("MD5", "Calculate an MD5 digest for compatibility checks") { openUtility("md5") }
        tile("Cipher / AES-GCM", "Encrypt and decrypt text using a passphrase and authenticated AES-GCM") {
            openUtility("aes")
        }

        section("OTHER")
        tile("Timestamp", "Convert Unix timestamps and local date/time") { openUtility("timestamp") }
        tile("Certificate Extract / CA Hash", "Parse a PEM or DER certificate, inspect it and export PEM") {
            openUtility("certificate")
        }
        tile("RegExp", "Test a regular expression and inspect all matches") { openUtility("regexp") }
        tile("QR Code", "Generate a QR image from text or a URL") { openUtility("qrcode") }
    }

    private fun openUtility(mode: String) {
        startActivity(Intent(this, UtilityToolsActivity::class.java).putExtra(UtilityToolsActivity.EXTRA_MODE, mode))
    }

    private fun section(label: String) {
        root.addView(spacer(14))
        root.addView(text(label, 12f, GOLD, true))
        root.addView(spacer(6))
    }

    private fun tile(title: String, description: String, action: () -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(CARD)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), EDGE)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        card.addView(text(title, 16f, WHITE, true))
        card.addView(text(description, 12f, MUTED))
        root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = KniText.tr(this@ToolboxActivity, value)
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
        }

    private fun spacer(height: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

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
