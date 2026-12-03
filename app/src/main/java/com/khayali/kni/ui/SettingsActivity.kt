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

class SettingsActivity : KniActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(DARK) }
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "settings"))
        setContentView(page)

        root.addView(text("SETTINGS", 24f, GOLD, true))
        root.addView(text("Application behavior and network architecture", 13f, MUTED))
        group(root, "LANGUAGE")
        root.addView(text("Language", 13f, WHITE, true))
        val languageRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LOCALE
        }
        languageRow.addView(
            button("العربية") { chooseLanguage(KniLocale.LANGUAGE_ARABIC) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) },
        )
        languageRow.addView(
            button("English") { chooseLanguage(KniLocale.LANGUAGE_ENGLISH) },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        root.addView(languageRow)
        group(root, "PROXY MODE")
        root.addView(text(
            "KNI Proxy listens on 127.0.0.1:8080 for HTTP requests and HTTPS CONNECT tunnels. SOCKS5 listens on 127.0.0.1:1080 for arbitrary TCP streams and UDP ASSOCIATE datagrams. If port 1080 is occupied, KNI selects an available loopback port and displays it on the Requests screen.",
            13f, WHITE,
        ))
        root.addView(text(
            "Only applications or clients that actually send connections to the HTTP or SOCKS5 listener are captured. A native socket that bypasses both proxies is outside Proxy Mode.",
            13f, WHITE,
        ))
        root.addView(text(
            "SOCKS5 records TCP/UDP metadata and bounded raw byte previews. TLS payloads remain encrypted; plaintext requires a supported TLS interception path and client trust in the KNI CA. WebSocket frames inside encrypted WSS are not decoded by raw SOCKS capture.",
            12f, MUTED,
        ))
        root.addView(text(
            "To keep the VPNIFY U.S. exit route, VPNIFY must route the KNI application itself through its tunnel. KNI does not change VPNIFY, Android global proxy, Private DNS or Wi-Fi DNS. Verify the public egress IP while Proxy Mode is running.",
            12f, MUTED,
        ))
        group(root, "VPN CAPTURE")
        root.addView(text(
            "VPN Capture uses Android VpnService and takes the single VPN slot for this user/profile. Starting it stops the active VPN service, including VPNIFY. Its current upstream sockets use the physical underlay to avoid a TUN loop; therefore this mode does not retain VPNIFY's U.S. egress identity.",
            13f, WHITE,
        ))
        root.addView(text(
            "Full-device capture through the existing VPNIFY tunnel requires an integration or tunnel-chaining endpoint supplied by that VPN provider, or a KNI-owned tunnel with an equivalent server profile. A second VpnService cannot run beside VPNIFY.",
            12f, MUTED,
        ))
        group(root, "TOOLS & DATA")
        action(root, "System Proxy Routing", "Manage Android global HTTP proxy through optional Shizuku integration") {
            startActivity(Intent(this, ProxyRoutingActivity::class.java))
        }
        action(root, "DNS Configuration", "Manage KNI DNS profiles") {
            startActivity(Intent(this, DnsConfigurationActivity::class.java))
        }
        action(root, "VPN Capture", "Configure optional separate capture") {
            startActivity(Intent(this, VpnCaptureActivity::class.java))
        }
        action(root, "Toolbox", "HTTP, WebSocket, formatters and encoders") {
            startActivity(Intent(this, ToolboxActivity::class.java))
        }
        group(root, "BUILD")
        root.addView(text("Khayali Network Inspector · Android 13 target · Local-first traffic storage", 12f, MUTED))
    }

    private fun chooseLanguage(language: String) {
        KniLocale.setLanguage(this, language)
        Toast.makeText(this, KniText.tr(this, "Language preference saved."), Toast.LENGTH_SHORT).show()
        recreate()
    }

    private fun button(label: String, click: () -> Unit) = android.widget.Button(this).apply {
        text = KniText.tr(this@SettingsActivity, label)
        isAllCaps = false
        setTextColor(Color.BLACK)
        setBackgroundColor(GOLD)
        setOnClickListener { click() }
    }

    private fun group(root: LinearLayout, label: String) {
        root.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(16)) })
        root.addView(text(label, 11f, GOLD, true))
        root.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(6)) })
    }

    private fun action(root: LinearLayout, label: String, detail: String, click: () -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(CARD)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), EDGE)
            }
            setOnClickListener { click() }
        }
        card.addView(text(label, 14f, WHITE, true))
        card.addView(text(detail, 11f, MUTED))
        root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = KniText.tr(this@SettingsActivity, value)
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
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
