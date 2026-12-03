package com.khayali.kni.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class ConfigActivity : KniActivity() {
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(DARK) }
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "config"))
        setContentView(page)
        buildUi()
    }

    private fun buildUi() {
        root.addView(text("CONFIG", 24f, GOLD, true))
        root.addView(text("Traffic organization, routing rules and execution controls", 13f, MUTED))
        group("TRAFFIC")
        item("Favorites", "Saved traffic records retained by KNI", true) {
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_FAVORITES_ONLY, true))
        }
        item("History", "Browse captured traffic and request details", true) {
            startActivity(Intent(this, MainActivity::class.java))
        }
        group("HOSTS & ROUTING")
        item("Hosts", "Exact and wildcard Hostname → IP mappings with preferred/backup addresses", true) {
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_SECTION, "hosts"))
        }
        item("Request Map", "URL/host request mapping rules", false) { unavailable("Request Map") }
        group("REQUEST CONTROL")
        item("Request Block", "Block matching requests before upstream forwarding", false) { unavailable("Request Block") }
        item("Request Rewrite", "Modify matching request/response fields", false) { unavailable("Request Rewrite") }
        item("Request Crypto", "AES-GCM, Base64 and text cryptography utilities", true) {
            startActivity(Intent(this, UtilityToolsActivity::class.java).putExtra(UtilityToolsActivity.EXTRA_MODE, "aes"))
        }
        group("AUTOMATION")
        item("Scripts", "Local JavaScript scratch runner; persistent traffic hooks are not wired yet", true) {
            startActivity(Intent(this, UtilityToolsActivity::class.java).putExtra(UtilityToolsActivity.EXTRA_MODE, "script"))
        }
        item("Breakpoints", "Pause live requests and resume/modify them", false) { unavailable("Breakpoints") }
        item("Network Throttling", "Latency and bandwidth profiles for proxied streams", false) { unavailable("Network Throttling") }
        item("Environment Variables", "Local {{variable}} values used by Compose and Repeat", true) {
            startActivity(Intent(this, EnvironmentVariablesActivity::class.java))
        }
        group("DNS & VPN")
        item("DNS Configuration", "DNS profiles, cache and query history", true) {
            startActivity(Intent(this, DnsConfigurationActivity::class.java))
        }
        item("VPN Capture", "Optional separate VPN mode; it replaces the currently active VPN", true) {
            startActivity(Intent(this, VpnCaptureActivity::class.java))
        }
        group("TLS & CERTIFICATES")
        item("Local CA Manager", "Create, export and inspect the KNI root CA; TLS interception is a separate feature", true) {
            startActivity(Intent(this, CertificateAuthorityActivity::class.java))
        }
        group("DIAGNOSTICS")
        item("Network Diagnostics", "Inspect the active VPN route and verify HTTP / SOCKS5 public egress", true) {
            startActivity(Intent(this, NetworkDiagnosticsActivity::class.java))
        }
    }

    private fun group(label: String) {
        root.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(12)) })
        root.addView(text(label, 11f, GOLD, true))
        root.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(5)) })
    }

    private fun item(title: String, description: String, enabled: Boolean, action: () -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(CARD)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), EDGE)
            }
            alpha = if (enabled) 1f else 0.58f
            setOnClickListener { action() }
        }
        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        titleRow.addView(text(title, 15f, WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
        titleRow.addView(text(if (enabled) "›" else "NOT IMPLEMENTED", if (enabled) 21f else 9f, if (enabled) GOLD else MUTED, true))
        card.addView(titleRow)
        card.addView(text(description, 11f, MUTED))
        root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
    }

    private fun unavailable(name: String) {
        Toast.makeText(this, "$name has no enforcement engine in this build yet.", Toast.LENGTH_LONG).show()
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = KniText.tr(this@ConfigActivity, value)
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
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
