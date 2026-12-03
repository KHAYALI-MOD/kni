package com.khayali.kni.ui

import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.khayali.kni.net.NetworkExitClassifier
import com.khayali.kni.service.ProxyForegroundService
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class NetworkDiagnosticsActivity : KniActivity() {
    private lateinit var networkSummary: TextView
    private lateinit var listenerSummary: TextView
    private lateinit var httpResult: TextView
    private lateinit var socksResult: TextView
    private lateinit var httpButton: Button
    private lateinit var socksButton: Button
    private val worker = Executors.newSingleThreadExecutor()
    private var testRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(DARK)
        }
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LOCALE
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "config"))
        setContentView(page)

        root.addView(text("NETWORK DIAGNOSTICS", 24f, GOLD, true))
        root.addView(text("Inspect the Android default network and test the public exit IP through each KNI proxy listener.", 13f, MUTED))
        group(root, "ACTIVE ANDROID NETWORK")
        networkSummary = panel(root, "Reading active network…")
        group(root, "KNI PROXY LISTENERS")
        listenerSummary = panel(root, "Reading proxy state…")
        group(root, "PUBLIC EGRESS TEST")
        root.addView(text("Each test sends one HTTPS request through the selected local proxy to ipwho.is. The service receives the public exit IP and estimates its country and network provider. Nothing is sent until you press a test button.", 12f, MUTED))
        httpResult = panel(root, KniText.tr(this, "Not tested"))
        httpButton = button("TEST HTTP PROXY EGRESS") {
            runProbe(Proxy.Type.HTTP, ProxyForegroundService.PROXY_PORT)
        }
        root.addView(httpButton, matchWidth())
        socksResult = panel(root, KniText.tr(this, "Not tested"))
        socksButton = button("TEST SOCKS5 PROXY EGRESS") {
            val prefs = getSharedPreferences(ProxyForegroundService.PREFS, MODE_PRIVATE)
            val port = prefs.getInt(ProxyForegroundService.KEY_SOCKS_PORT, ProxyForegroundService.SOCKS_PORT)
            runProbe(Proxy.Type.SOCKS, port)
        }
        root.addView(socksButton, matchWidth())
        group(root, "INTERPRETATION")
        root.addView(text("A VPN transport flag does not identify the VPN provider. Compare the country code returned through HTTP and SOCKS5 while VPNIFY is connected. US confirms the country reported for that specific proxy request; it does not prove the VPN provider name. City-level geolocation and VPN-detection labels are database estimates.", 12f, MUTED))
        refreshState()
    }

    override fun onResume() {
        super.onResume()
        if (::networkSummary.isInitialized) refreshState()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun refreshState() {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork
        if (network == null) {
            networkSummary.text = KniText.tr(this, "No active default network.")
        } else {
            val capabilities = connectivity.getNetworkCapabilities(network)
            val link = connectivity.getLinkProperties(network)
            val transports = buildList {
                if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) add("VPN")
                if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("Wi-Fi")
                if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("Cellular")
                if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("Ethernet")
            }.joinToString(" / ").ifBlank { KniText.tr(this, "Unknown") }
            val validated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            val dns = link?.dnsServers?.joinToString { it.hostAddress ?: it.toString() }
                ?.takeIf { it.isNotBlank() } ?: KniText.tr(this, "Not available")
            networkSummary.text = buildString {
                appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "Transport") + ": " + transports)
                appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "VPN transport") + ": " +
                    KniText.tr(this@NetworkDiagnosticsActivity, if ("VPN" in transports) "Yes" else "No"))
                appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "Internet validation") + ": " +
                    KniText.tr(this@NetworkDiagnosticsActivity, if (validated) "Validated" else "Not validated"))
                append(KniText.tr(this@NetworkDiagnosticsActivity, "DNS servers") + ": " + dns)
            }
        }

        val prefs = getSharedPreferences(ProxyForegroundService.PREFS, MODE_PRIVATE)
        val running = prefs.getBoolean(ProxyForegroundService.KEY_RUNNING, false)
        val socksPort = prefs.getInt(ProxyForegroundService.KEY_SOCKS_PORT, ProxyForegroundService.SOCKS_PORT)
        listenerSummary.text = buildString {
            appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "HTTP proxy") + ": 127.0.0.1:" +
                ProxyForegroundService.PROXY_PORT + " · " +
                KniText.tr(this@NetworkDiagnosticsActivity, if (running) "RUNNING" else "STOPPED"))
            append(KniText.tr(this@NetworkDiagnosticsActivity, "SOCKS5 proxy") + ": 127.0.0.1:" +
                socksPort + " · " +
                KniText.tr(this@NetworkDiagnosticsActivity, if (running) "RUNNING" else "STOPPED"))
            if (!running) {
                prefs.getString(ProxyForegroundService.KEY_ERROR, null)?.let {
                    appendLine()
                    append(KniText.tr(this@NetworkDiagnosticsActivity, "Error") + ": " + it)
                }
            }
            prefs.getString(ProxyForegroundService.KEY_SOCKS_ERROR, null)?.let {
                appendLine()
                append(KniText.tr(this@NetworkDiagnosticsActivity, "SOCKS5 error") + ": " + it)
            }
        }
    }

    private fun runProbe(proxyType: Proxy.Type, port: Int) {
        if (testRunning) return
        val prefs = getSharedPreferences(ProxyForegroundService.PREFS, MODE_PRIVATE)
        if (!prefs.getBoolean(ProxyForegroundService.KEY_RUNNING, false)) {
            val message = KniText.tr(this, "Start Proxy Mode first from the Requests screen.")
            if (proxyType == Proxy.Type.HTTP) httpResult.text = message else socksResult.text = message
            return
        }
        if (port !in 1..65535) {
            val message = KniText.tr(this, "Proxy listener port is invalid.")
            if (proxyType == Proxy.Type.HTTP) httpResult.text = message else socksResult.text = message
            return
        }
        testRunning = true
        httpButton.isEnabled = false
        socksButton.isEnabled = false
        val resultView = if (proxyType == Proxy.Type.HTTP) httpResult else socksResult
        resultView.setTextColor(WHITE)
        resultView.text = KniText.tr(this, "Testing selected proxy egress…")
        worker.execute {
            val result = runCatching { performProbe(proxyType, port) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                testRunning = false
                httpButton.isEnabled = true
                socksButton.isEnabled = true
                result.fold(
                    onSuccess = { probe ->
                        val isUs = NetworkExitClassifier.isUnitedStates(probe.countryCode)
                        resultView.setTextColor(if (isUs) SUCCESS else WARNING)
                        resultView.text = formatProbeResult(proxyType, probe, isUs)
                    },
                    onFailure = { error ->
                        resultView.setTextColor(WARNING)
                        resultView.text = KniText.tr(this, "Egress test failed") + ": " +
                            (error.message ?: error.javaClass.simpleName)
                    },
                )
            }
        }
    }

    private fun performProbe(proxyType: Proxy.Type, port: Int): EgressProbe {
        val localProxy = Proxy(proxyType, InetSocketAddress("127.0.0.1", port))
        val client = OkHttpClient.Builder()
            .proxy(localProxy)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        val request = Request.Builder().url(IP_LOOKUP_URL).header("Accept", "application/json").get().build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("HTTP " + response.code + ": " + body.take(180))
            val json = JSONObject(body)
            if (!json.optBoolean("success", false)) {
                throw IOException(json.optString("message", "IP lookup returned success=false"))
            }
            val connection = json.optJSONObject("connection")
            val security = json.optJSONObject("security")
            val isp = connection?.optString("isp").orEmpty().takeUnless { it.isBlank() || it == "null" }
                ?: connection?.optString("org").orEmpty().takeUnless { it.isBlank() || it == "null" } ?: ""
            val vpnDetected = if (security != null && security.has("vpn")) security.optBoolean("vpn") else null
            return EgressProbe(
                ip = json.optString("ip").takeUnless { it.isBlank() || it == "null" }.orEmpty(),
                country = json.optString("country").takeUnless { it == "null" }.orEmpty(),
                countryCode = json.optString("country_code").takeUnless { it == "null" }.orEmpty(),
                region = json.optString("region").takeUnless { it == "null" }.orEmpty(),
                city = json.optString("city").takeUnless { it == "null" }.orEmpty(),
                isp = isp,
                vpnDetected = vpnDetected,
            )
        }
    }

    private fun formatProbeResult(proxyType: Proxy.Type, probe: EgressProbe, isUs: Boolean): String =
        buildString {
            val title = if (proxyType == Proxy.Type.HTTP) "HTTP proxy egress" else "SOCKS5 proxy egress"
            appendLine(KniText.tr(this@NetworkDiagnosticsActivity, title))
            appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "Public IP") + ": " +
                probe.ip.ifBlank { KniText.tr(this@NetworkDiagnosticsActivity, "Not available") })
            appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "Country") + ": " +
                probe.country.ifBlank { KniText.tr(this@NetworkDiagnosticsActivity, "Not available") })
            appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "Country code") + ": " +
                probe.countryCode.ifBlank { KniText.tr(this@NetworkDiagnosticsActivity, "Not available") })
            if (probe.region.isNotBlank()) appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "Region") + ": " + probe.region)
            if (probe.city.isNotBlank()) appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "City") + ": " + probe.city)
            appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "ISP / organization") + ": " +
                probe.isp.ifBlank { KniText.tr(this@NetworkDiagnosticsActivity, "Not available") })
            val vpn = probe.vpnDetected?.let {
                KniText.tr(this@NetworkDiagnosticsActivity, if (it) "Yes" else "No")
            } ?: KniText.tr(this@NetworkDiagnosticsActivity, "Not available")
            appendLine(KniText.tr(this@NetworkDiagnosticsActivity, "VPN detected by lookup service") + ": " + vpn)
            append(KniText.tr(this@NetworkDiagnosticsActivity,
                if (isUs) "US country code observed for this proxy request."
                else "This proxy request did not report a US country code."))
        }

    private fun group(root: LinearLayout, label: String) {
        root.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(14)) })
        root.addView(text(label, 11f, GOLD, true))
        root.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(5)) })
    }

    private fun panel(root: LinearLayout, initial: String): TextView {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(CARD)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), EDGE)
            }
        }
        val value = text(initial, 12f, WHITE)
        box.addView(value)
        root.addView(box, matchWidth(dp(7)))
        return value
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = KniText.tr(this@NetworkDiagnosticsActivity, value)
            textSize = size
            setTextColor(color)
            textDirection = View.TEXT_DIRECTION_LOCALE
            setPadding(0, dp(3), 0, dp(3))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = KniText.tr(this@NetworkDiagnosticsActivity, label)
        isAllCaps = false
        setTextColor(Color.BLACK)
        setBackgroundColor(GOLD)
        setOnClickListener { action() }
    }

    private fun matchWidth(bottom: Int = 0) =
        LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(bottom) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private data class EgressProbe(
        val ip: String,
        val country: String,
        val countryCode: String,
        val region: String,
        val city: String,
        val isp: String,
        val vpnDetected: Boolean?,
    )

    companion object {
        private const val IP_LOOKUP_URL = "https://ipwho.is/"
        private const val DARK = 0xFF101010.toInt()
        private const val CARD = 0xFF1B1B1B.toInt()
        private const val EDGE = 0xFF353535.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
        private const val SUCCESS = 0xFF66D18F.toInt()
        private const val WARNING = 0xFFFFB86C.toInt()
    }
}
