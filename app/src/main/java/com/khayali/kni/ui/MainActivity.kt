package com.khayali.kni.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.khayali.kni.KniApplication
import com.khayali.kni.db.HostOverrideEntity
import com.khayali.kni.db.TrafficEntity
import com.khayali.kni.service.ProxyForegroundService
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var hostList: LinearLayout
    private lateinit var trafficList: LinearLayout
    private lateinit var hostnameInput: EditText
    private lateinit var ipInput: EditText
    private lateinit var portInput: EditText
    private lateinit var remarkInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(16, 16, 16)
        window.navigationBarColor = Color.rgb(16, 16, 16)
        buildUi()
        refreshData()
    }

    override fun onResume() {
        super.onResume()
        if (::root.isInitialized) refreshData()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply { setBackgroundColor(DARK) }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(28))
        }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(text("⚜  KHAYALI NETWORK INSPECTOR", 22f, GOLD, true))
        root.addView(text("Phase 1A · Local HTTP Proxy", 13f, MUTED))
        root.addView(spacer(16))

        section("PROXY STATUS")
        statusText = text("Checking proxy state…", 15f, WHITE)
        root.addView(statusText)
        val controls = row()
        controls.addView(button("START PROXY") { startProxy() }, weighted())
        controls.addView(button("STOP") { stopProxy() }, weighted())
        root.addView(controls)
        root.addView(text(
            "Listener: 127.0.0.1:8080\nConfigure a test client to use this proxy manually. KNI does not change VPNIFY, Wi-Fi proxy, or DNS settings.",
            12f, MUTED,
        ))

        root.addView(spacer(18))
        section("HOSTNAME → IP OVERRIDE")
        hostnameInput = edit("api.example.com", "Hostname")
        ipInput = edit("192.0.2.10", "Numeric IPv4/IPv6")
        portInput = edit("443", "Port (optional; blank = all ports)")
        remarkInput = edit("Optional note", "Remark (optional)")
        root.addView(hostnameInput)
        root.addView(ipInput)
        root.addView(portInput)
        root.addView(remarkInput)
        root.addView(button("SAVE HOST MAPPING") { saveHostMapping() })
        hostList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(hostList)

        root.addView(spacer(18))
        section("CAPTURED TRAFFIC")
        root.addView(button("REFRESH") { refreshData() })
        trafficList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(trafficList)

        root.addView(spacer(18))
        root.addView(text(
            "Current limits: HTTP/1.1 forwarding and CONNECT tunneling only. CONNECT contents remain encrypted; TLS MITM, HTTP/2 parsing, UDP/QUIC capture, and device-wide capture are not part of this build.",
            12f, MUTED,
        ))
    }

    private fun startProxy() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
        try {
            ContextCompat.startForegroundService(this, Intent(this, ProxyForegroundService::class.java))
            statusText.text = "Starting proxy…"
            statusText.setTextColor(GOLD)
            statusText.postDelayed({ refreshData() }, 700)
        } catch (error: Exception) {
            statusText.text = "Could not start: ${error.message}"
            statusText.setTextColor(Color.RED)
        }
    }

    private fun stopProxy() {
        startService(
            Intent(this, ProxyForegroundService::class.java)
                .setAction(ProxyForegroundService.ACTION_STOP),
        )
        statusText.text = "Stopping proxy…"
        statusText.postDelayed({ refreshData() }, 400)
    }

    private fun saveHostMapping() {
        val host = hostnameInput.text.toString()
        val ip = ipInput.text.toString()
        val portText = portInput.text.toString().trim()
        val port = if (portText.isEmpty()) null else portText.toIntOrNull()
        if (portText.isNotEmpty() && port == null) {
            toast("Port must be a number")
            return
        }
        val remark = remarkInput.text.toString()
        worker.execute {
            val result = runCatching {
                (application as KniApplication).hostOverrideEngine.put(host, ip, port, remark)
            }
            runOnUiThread {
                result.onSuccess {
                    toast("Host Override saved")
                    refreshData()
                }.onFailure {
                    toast(it.message ?: "Could not save mapping")
                }
            }
        }
    }

    private fun refreshData() {
        if (!::statusText.isInitialized) return
        worker.execute {
            val app = application as KniApplication
            val mappings = runCatching { app.hostOverrideEngine.list() }.getOrDefault(emptyList())
            val traffic = runCatching { app.database.trafficDao().latest(100) }.getOrDefault(emptyList())
            val prefs = getSharedPreferences(ProxyForegroundService.PREFS, MODE_PRIVATE)
            val isRunning = prefs.getBoolean(ProxyForegroundService.KEY_RUNNING, false)
            val error = prefs.getString(ProxyForegroundService.KEY_ERROR, null)
            runOnUiThread {
                statusText.text = when {
                    isRunning -> "● RUNNING  ·  127.0.0.1:8080"
                    !error.isNullOrBlank() -> "STOPPED  ·  $error"
                    else -> "○ STOPPED"
                }
                statusText.setTextColor(if (isRunning) GREEN else if (!error.isNullOrBlank()) Color.RED else MUTED)
                showMappings(mappings)
                showTraffic(traffic)
            }
        }
    }

    private fun showMappings(items: List<HostOverrideEntity>) {
        hostList.removeAllViews()
        if (items.isEmpty()) {
            hostList.addView(text("No Host Overrides saved.", 12f, MUTED))
            return
        }
        items.forEach { item ->
            val line = row()
            val label = text(
                "${item.hostname}${item.port?.let { ":$it" } ?: " (all ports)"}\n→ ${item.ipAddress}${item.remark?.let { "\n$it" } ?: ""}",
                13f, WHITE,
            )
            line.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(button("DELETE") {
                worker.execute {
                    (application as KniApplication).hostOverrideEngine.delete(item.id)
                    runOnUiThread { refreshData() }
                }
            })
            hostList.addView(line)
            hostList.addView(divider())
        }
    }

    private fun showTraffic(items: List<TrafficEntity>) {
        trafficList.removeAllViews()
        if (items.isEmpty()) {
            trafficList.addView(text("No traffic captured yet. Configure a client to use 127.0.0.1:8080.", 12f, MUTED))
            return
        }
        items.forEach { item ->
            val label = buildString {
                append(item.method).append("  ").append(item.hostname.ifBlank { "Unknown host" })
                append(":").append(item.port)
                append("\nIP: ").append(item.connectedIp ?: "not connected")
                append("  ·  ").append(item.statusCode ?: "ERR")
                if (!item.error.isNullOrBlank()) append("\n").append(item.error)
                else append("  ·  ").append(item.durationMs).append(" ms")
            }
            val card = text(label, 13f, WHITE).apply {
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener { showTrafficDetails(item) }
            }
            trafficList.addView(card)
            trafficList.addView(divider())
        }
    }

    private fun showTrafficDetails(item: TrafficEntity) {
        val req = item.requestHeaders + "\n" + previewText(item.requestBodyPreview, item.requestBodyTruncated)
        val res = item.responseHeaders + "\n" + previewText(item.responseBodyPreview, item.responseBodyTruncated)
        val details = buildString {
            append("URL: ").append(item.url).append("\n")
            append("Host: ").append(item.hostname).append("\n")
            append("Connected IP: ").append(item.connectedIp).append("\n")
            append("Resolution: ").append(item.resolutionSource).append("\n")
            append("Status: ").append(item.statusCode).append("\n")
            append("Duration: ").append(item.durationMs).append(" ms\n\n")
            append("--- REQUEST ---\n").append(req)
            append("\n\n--- RESPONSE ---\n").append(res)
            item.error?.let { append("\n\nERROR: ").append(it) }
        }
        AlertDialog.Builder(this)
            .setTitle("Traffic #${item.id}")
            .setMessage(details)
            .setPositiveButton("CLOSE", null)
            .show()
    }

    private fun previewText(bytes: ByteArray?, truncated: Boolean): String {
        if (bytes == null || bytes.isEmpty()) return "(no captured body preview)"
        val text = String(bytes, StandardCharsets.UTF_8)
        return text + if (truncated) "\n[preview truncated at 10 KiB]" else ""
    }

    private fun edit(hintText: String, description: String): EditText {
        return EditText(this).apply {
            hint = "$description · $hintText"
            setHintTextColor(MUTED)
            setTextColor(WHITE)
            textSize = 14f
            setSingleLine(true)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(32, 32, 32))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(72, 72, 72))
            }
            val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48))
            params.bottomMargin = dp(8)
            layoutParams = params
        }
    }

    private fun section(value: String) {
        root.addView(text(value, 13f, GOLD, true))
        root.addView(spacer(6))
    }

    private fun button(value: String, action: () -> Unit): Button = Button(this).apply {
        text = value
        setTextColor(Color.BLACK)
        setBackgroundColor(GOLD)
        textSize = 12f
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun row() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun weighted() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
        marginEnd = dp(6)
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(Color.rgb(55, 55, 55))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        }
    }

    private fun spacer(height: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQUEST_NOTIFICATIONS = 4102
        private const val DARK = 0xFF101010.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
        private const val GREEN = 0xFF69C58A.toInt()
    }
}
