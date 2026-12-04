package com.khayali.kni.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.khayali.kni.KniApplication
import com.khayali.kni.R
import com.khayali.kni.db.HostOverrideEntity
import com.khayali.kni.db.TrafficEntity
import com.khayali.kni.http.HttpRequestDraft
import com.khayali.kni.net.HostOverrideFailureSuggestions
import com.khayali.kni.net.HostOverrideSuggestion
import com.khayali.kni.service.ProxyForegroundService
import java.nio.charset.StandardCharsets
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

class MainActivity : KniActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var favoritesOnly = false
    private lateinit var trafficFilterButton: Button
    private lateinit var root: LinearLayout
    private lateinit var contentScroll: ScrollView
    private lateinit var statusText: TextView
    private lateinit var hostList: LinearLayout
    private lateinit var trafficList: LinearLayout
    private lateinit var trafficSearchInput: EditText
    private lateinit var hostnameInput: EditText
    private lateinit var ipInput: EditText
    private lateinit var backupIpsInput: EditText
    private lateinit var expiryMinutesInput: EditText
    private lateinit var failoverCheckbox: CheckBox
    private lateinit var portInput: EditText
    private lateinit var remarkInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(16, 16, 16)
        window.navigationBarColor = Color.rgb(16, 16, 16)
        favoritesOnly = intent.getBooleanExtra(EXTRA_FAVORITES_ONLY, false)
        buildUi()
        refreshData()
    }

    override fun onResume() {
        super.onResume()
        if (::root.isInitialized) {
            refreshData()
            if (intent.getStringExtra(EXTRA_OPEN_SECTION) == "hosts") {
                contentScroll.post { contentScroll.smoothScrollTo(0, hostnameInput.top) }
                intent.removeExtra(EXTRA_OPEN_SECTION)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        favoritesOnly = intent.getBooleanExtra(EXTRA_FAVORITES_ONLY, false)
        if (::trafficFilterButton.isInitialized) {
            trafficFilterButton.text = if (favoritesOnly) "SHOW ALL TRAFFIC" else "SHOW FAVORITES ONLY"
            refreshData()
        }
        if (::contentScroll.isInitialized && intent.getStringExtra(EXTRA_OPEN_SECTION) == "hosts") {
            contentScroll.post { contentScroll.smoothScrollTo(0, hostnameInput.top) }
        }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(DARK)
        }
        contentScroll = ScrollView(this).apply { setBackgroundColor(DARK) }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(28))
        }
        contentScroll.addView(root)
        page.addView(contentScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "requests"))
        setContentView(page)

        root.addView(text("⚜  KHAYALI NETWORK INSPECTOR", 22f, GOLD, true))
        root.addView(text("Phase 4B · Requests + Host Override + DNS + Proxy / VPN Capture", 13f, MUTED))
        root.addView(spacer(16))

        section("PROXY STATUS")
        statusText = text("Checking proxy state…", 15f, WHITE)
        root.addView(statusText)
        val controls = row()
        controls.addView(button("START PROXY") { startProxy() }, weighted())
        controls.addView(button("STOP") { stopProxy() }, weighted())
        root.addView(controls)
        root.addView(text(
            "HTTP Proxy: 127.0.0.1:8080\nSOCKS5 Proxy: 127.0.0.1:1080 (TCP + UDP ASSOCIATE)\nConfigure each client to use one of these listeners. Direct sockets that bypass both proxies are not captured.",
            12f, MUTED,
        ))

        root.addView(spacer(8))
        root.addView(button("OPEN DNS CONFIGURATION CENTER") {
            startActivity(Intent(this, DnsConfigurationActivity::class.java))
        })

        root.addView(spacer(8))
        root.addView(button("OPEN VPN CAPTURE MODE (SEPARATE VPN)") {
            startActivity(Intent(this, VpnCaptureActivity::class.java))
        })
        root.addView(spacer(8))
        root.addView(button("COMPOSE HTTP REQUEST") {
            startActivity(Intent(this, RequestComposerActivity::class.java))
        })

        root.addView(spacer(18))
        section("HOSTNAME → IP OVERRIDE")
        hostnameInput = edit("api.example.com or *.example.com", "Hostname / wildcard")
        ipInput = edit("192.0.2.10", "Preferred numeric IPv4/IPv6")
        backupIpsInput = edit("192.0.2.11, 2001:db8::2", "Backup IPs (comma-separated)")
        portInput = edit("443", "Port (optional; blank = all ports)")
        expiryMinutesInput = edit("60", "Expires in minutes (blank = permanent)")
        remarkInput = edit("Optional note", "Remark (optional)")
        failoverCheckbox = CheckBox(this).apply {
            text = "Try backup IPs automatically if preferred IP fails"
            setTextColor(WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(GOLD)
            isChecked = true
        }
        root.addView(hostnameInput)
        root.addView(ipInput)
        root.addView(backupIpsInput)
        root.addView(portInput)
        root.addView(expiryMinutesInput)
        root.addView(remarkInput)
        root.addView(failoverCheckbox)
        root.addView(button("SAVE / UPDATE HOST MAPPING") { saveHostMapping() })
        hostList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(hostList)

        root.addView(spacer(18))
        section("DATABASE BACKUP / RESTORE")
        val databaseActions = row()
        databaseActions.addView(button("EXPORT BACKUP") { createDatabaseBackup() }, weighted())
        databaseActions.addView(button("IMPORT BACKUP") { confirmDatabaseImport() }, weighted())
        root.addView(databaseActions)
        root.addView(text(
            "ZIP backups include the SQLite database and any pending WAL data. Import supports Phase 1A Room v1 and Phase 2 Room v2, then migrates the database through Room v4.",
            12f, MUTED,
        ))

        root.addView(spacer(18))
        section("CAPTURED TRAFFIC")
        trafficSearchInput = edit("URL, Host, IP, Method, Protocol", "Search stored traffic")
        root.addView(trafficSearchInput)
        val trafficControls = row()
        trafficControls.addView(button("SEARCH") { refreshData() }, weighted())
        trafficControls.addView(button("CLEAR") {
            trafficSearchInput.setText("")
            refreshData()
        }, weighted())
        trafficFilterButton = button(if (favoritesOnly) "SHOW ALL TRAFFIC" else "SHOW FAVORITES ONLY") {
            favoritesOnly = !favoritesOnly
            trafficFilterButton.text = if (favoritesOnly) "SHOW ALL TRAFFIC" else "SHOW FAVORITES ONLY"
            refreshData()
        }
        trafficControls.addView(trafficFilterButton, weighted())
        root.addView(trafficControls)
        trafficList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(trafficList)

        root.addView(spacer(18))
        root.addView(text(
            "Proxy Mode currently handles explicitly proxied HTTP/1.x and opaque CONNECT; it does not capture direct UDP/QUIC or transparently decrypt TLS. Optional VPN Capture records raw IPv4/IPv6 PCAP plus TCP/UDP flow metadata, but takes Android's VPN slot and does not preserve VPNIFY.",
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
        val hasSystemProxyBackup = getSharedPreferences(
            ProxyRoutingState.PREFERENCES,
            MODE_PRIVATE,
        ).getBoolean(ProxyRoutingState.KEY_HAS_SNAPSHOT, false)
        if (hasSystemProxyBackup) {
            startActivity(
                Intent(this, ProxyRoutingActivity::class.java)
                    .putExtra(ProxyRoutingActivity.EXTRA_STOP_AFTER_RESTORE, true),
            )
            statusText.text = "Restore the saved Android proxy before stopping KNI."
            return
        }
        stopProxyService()
    }

    private fun stopProxyService() {
        startService(
            Intent(this, ProxyForegroundService::class.java)
                .setAction(ProxyForegroundService.ACTION_STOP),
        )
        statusText.text = "Stopping proxy…"
        statusText.postDelayed({ refreshData() }, 400)
    }

    private fun createDatabaseBackup() {
        val running = getSharedPreferences(ProxyForegroundService.PREFS, MODE_PRIVATE)
            .getBoolean(ProxyForegroundService.KEY_RUNNING, false)
        if (running) {
            toast("Stop the proxy before exporting a database backup")
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "KNI-database-backup.zip")
        }
        startActivityForResult(intent, REQUEST_EXPORT_DATABASE)
    }

    private fun confirmDatabaseImport() {
        val running = getSharedPreferences(ProxyForegroundService.PREFS, MODE_PRIVATE)
            .getBoolean(ProxyForegroundService.KEY_RUNNING, false)
        if (running) {
            toast("Stop the proxy before importing a database backup")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Replace KNI database?")
            .setMessage(
                "The selected ZIP will replace current traffic and Host Override records. " +
                    "Phase 1A database v1 and Phase 2 database v2 are supported and will be migrated to Room v4. " +
                    "Export a backup of the current database first if it contains data you need.",
            )
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CHOOSE BACKUP") { _, _ ->
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                }
                startActivityForResult(intent, REQUEST_IMPORT_DATABASE)
            }
            .show()
    }

    @Deprecated("Uses the platform document picker for Android 13 compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return

        if (requestCode == REQUEST_EXPORT_DATABASE || requestCode == REQUEST_IMPORT_DATABASE) {
            val running = getSharedPreferences(ProxyForegroundService.PREFS, MODE_PRIVATE)
                .getBoolean(ProxyForegroundService.KEY_RUNNING, false)
            if (running) {
                toast("Stop the proxy before transferring the database")
                return
            }
        }

        worker.execute {
            val result = runCatching {
                when (requestCode) {
                    REQUEST_EXPORT_DATABASE -> {
                        contentResolver.openOutputStream(uri)?.use {
                            (application as KniApplication).exportDatabaseBackup(it)
                        } ?: throw java.io.IOException("Could not open the selected backup destination")
                    }
                    REQUEST_IMPORT_DATABASE -> {
                        contentResolver.openInputStream(uri)?.use {
                            (application as KniApplication).importDatabaseBackup(it)
                        } ?: throw java.io.IOException("Could not open the selected backup file")
                    }
                    else -> return@execute
                }
            }
            runOnUiThread {
                result.onSuccess {
                    toast(
                        if (requestCode == REQUEST_EXPORT_DATABASE) {
                            "KNI database backup exported"
                        } else {
                            "Database restored; Room migration completed"
                        },
                    )
                    refreshData()
                }.onFailure {
                    toast(it.message ?: "Database transfer failed")
                }
            }
        }
    }

    private fun saveHostMapping() {
        val host = hostnameInput.text.toString()
        val ip = ipInput.text.toString()
        val backupIps = backupIpsInput.text.toString()
            .split(',', ';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val portText = portInput.text.toString().trim()
        val port = if (portText.isEmpty()) null else portText.toIntOrNull()
        if (portText.isNotEmpty() && port == null) {
            toast("Port must be a number")
            return
        }
        val expiryText = expiryMinutesInput.text.toString().trim()
        val expiryMinutes = if (expiryText.isEmpty()) null else expiryText.toLongOrNull()
        if (expiryText.isNotEmpty() && (expiryMinutes == null || expiryMinutes !in 1L..525600L)) {
            toast("Expiration must be between 1 and 525600 minutes")
            return
        }
        val expiresAt = expiryMinutes?.let { System.currentTimeMillis() + it * 60_000L }
        val remark = remarkInput.text.toString()
        val failoverEnabled = failoverCheckbox.isChecked
        worker.execute {
            val result = runCatching {
                (application as KniApplication).hostOverrideEngine.put(
                    host, ip, port, remark, backupIps, expiresAt, failoverEnabled,
                )
            }
            runOnUiThread {
                result.onSuccess {
                    toast("Host Override saved and applied to KNI outbound resolution")
                    refreshData()
                }.onFailure {
                    toast(it.message ?: "Could not save mapping")
                }
            }
        }
    }

    private fun refreshData() {
        if (!::statusText.isInitialized) return
        val searchQuery = trafficSearchInput.text.toString().trim()
        val showFavorites = favoritesOnly
        worker.execute {
            val app = application as KniApplication
            val mappings = runCatching { app.hostOverrideEngine.list() }.getOrDefault(emptyList())
            val traffic = runCatching {
                app.database.trafficDao().search(searchQuery, showFavorites, 100)
            }.getOrDefault(emptyList())
            val prefs = getSharedPreferences(ProxyForegroundService.PREFS, MODE_PRIVATE)
            val isRunning = prefs.getBoolean(ProxyForegroundService.KEY_RUNNING, false)
            val error = prefs.getString(ProxyForegroundService.KEY_ERROR, null)
            val socksPort = prefs.getInt(
                ProxyForegroundService.KEY_SOCKS_PORT,
                ProxyForegroundService.SOCKS_PORT,
            )
            runOnUiThread {
                statusText.text = when {
                    isRunning -> "● " + getString(R.string.proxy_running_status, socksPort)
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
        val now = System.currentTimeMillis()
        items.forEach { item ->
            val addresses = item.orderedIpAddresses()
            val expiry = item.expiresAt?.let {
                if (it <= now) "EXPIRED" else "Expires: ${DateFormat.getDateTimeInstance().format(Date(it))}"
            } ?: "Permanent"
            val summary = buildString {
                append(item.hostname)
                append(item.port?.let { ":$it" } ?: " (all ports)")
                append("\nPreferred: ").append(addresses.first())
                if (addresses.size > 1) append("\nBackups: ").append(addresses.drop(1).joinToString(", "))
                append("\n").append(if (item.enabled) "ENABLED" else "DISABLED")
                append(" · ").append(if (item.favorite) "★ FAVORITE" else "Not favorite")
                append(" · ").append(expiry)
                append("\nFailover: ").append(if (item.failoverEnabled) "ON" else "OFF")
                item.remark?.let { append("\n").append(it) }
            }
            hostList.addView(text(summary, 12f, if (item.enabled && (item.expiresAt == null || item.expiresAt > now)) WHITE else MUTED))
            val firstActions = row()
            firstActions.addView(button(if (item.enabled) "DISABLE" else "ENABLE") {
                worker.execute {
                    (application as KniApplication).hostOverrideEngine.setEnabled(item.id, !item.enabled)
                    runOnUiThread { refreshData() }
                }
            }, weighted())
            firstActions.addView(button(if (item.favorite) "UNFAVORITE" else "FAVORITE") {
                worker.execute {
                    (application as KniApplication).hostOverrideEngine.setFavorite(item.id, !item.favorite)
                    runOnUiThread { refreshData() }
                }
            }, weighted())
            hostList.addView(firstActions)

            val secondActions = row()
            secondActions.addView(button("EDIT") { editHostMapping(item) }, weighted())
            secondActions.addView(button("DELETE") {
                worker.execute {
                    (application as KniApplication).hostOverrideEngine.delete(item.id)
                    runOnUiThread { refreshData() }
                }
            }, weighted())
            hostList.addView(secondActions)
            hostList.addView(divider())
        }
    }

    private fun editHostMapping(item: HostOverrideEntity) {
        hostnameInput.setText(item.hostname)
        ipInput.setText(item.ipAddress)
        backupIpsInput.setText(item.backupIps)
        portInput.setText(item.port?.toString().orEmpty())
        remarkInput.setText(item.remark.orEmpty())
        expiryMinutesInput.setText(
            item.expiresAt?.let {
                (((it - System.currentTimeMillis()).coerceAtLeast(60_000L) + 59_999L) / 60_000L).toString()
            }.orEmpty(),
        )
        failoverCheckbox.isChecked = item.failoverEnabled
        hostnameInput.requestFocus()
        toast("Mapping loaded into the editor")
    }

    private fun showTraffic(items: List<TrafficEntity>) {
        trafficList.removeAllViews()
        if (items.isEmpty()) {
            val emptyMessage = if (favoritesOnly) {
                "No favorite traffic records yet."
            } else {
                "No traffic captured yet. Configure a client to use 127.0.0.1:8080."
            }
            trafficList.addView(text(emptyMessage, 12f, MUTED))
            return
        }
        items.forEach { item ->
            val label = buildString {
                if (item.favorite) append("★  ")
                append(item.method).append("  ").append(item.hostname.ifBlank { "Unknown host" })
                append(":").append(item.port)
                append("\nIP: ").append(item.connectedIp ?: "not connected")
                append("  ·  ").append(item.statusCode ?: "ERR")
                if (!item.error.isNullOrBlank()) append("\n").append(item.error)
                else append("  ·  ").append(item.durationMs).append(" ms")
                item.remark?.takeIf { it.isNotBlank() }?.let { append("\nRemark: ").append(it) }
            }
            val card = text(label, 13f, WHITE).apply {
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener { showTrafficDetails(item) }
            }
            trafficList.addView(card)
            val primaryActions = row()
            primaryActions.addView(button(if (item.favorite) "UNFAVORITE" else "FAVORITE") {
                setTrafficFavorite(item)
            }, weighted())
            primaryActions.addView(button("REMARK") {
                editTrafficRemark(item)
            }, weighted())
            trafficList.addView(primaryActions)

            val recordActions = row()
            recordActions.addView(button("COPY") {
                showTrafficCopyMenu(card, item)
            }, weighted())
            recordActions.addView(button("DELETE") {
                confirmDeleteTraffic(item)
            }, weighted())
            trafficList.addView(recordActions)

            val hostOverrideSuggestion = HostOverrideFailureSuggestions.fromTraffic(item)
            if (hostOverrideSuggestion != null) {
                val suggestionActions = row()
                suggestionActions.addView(button("CONFIGURE HOST OVERRIDE") {
                    prepareHostOverrideFromFailure(item, hostOverrideSuggestion)
                }, weighted())
                trafficList.addView(suggestionActions)
            }

            if (canRepeatRequest(item)) {
                val requestActions = row()
                requestActions.addView(button("REPEAT") {
                    repeatTraffic(item)
                }.apply { isEnabled = !item.requestBodyTruncated }, weighted())
                requestActions.addView(button("REPEAT+") {
                    openRepeatEditor(item)
                }, weighted())
                trafficList.addView(requestActions)
            }
            trafficList.addView(divider())
        }
    }

    private fun prepareHostOverrideFromFailure(
        item: TrafficEntity,
        suggestion: HostOverrideSuggestion,
    ) {
        hostnameInput.setText(suggestion.hostname)
        ipInput.setText("")
        backupIpsInput.setText("")
        portInput.setText(suggestion.port.toString())
        remarkInput.setText("Suggested from DNS failure #${item.id}")
        failoverCheckbox.isChecked = true
        contentScroll.post { contentScroll.smoothScrollTo(0, hostnameInput.top) }
        toast(KniText.tr(this, "Enter a reachable numeric IP; KNI will not guess addresses."))
    }

    private fun setTrafficFavorite(item: TrafficEntity) {
        worker.execute {
            val result = runCatching {
                (application as KniApplication).database.trafficDao()
                    .setFavorite(item.id, !item.favorite)
            }
            runOnUiThread {
                result.onSuccess { refreshData() }
                    .onFailure { toast(it.message ?: "Could not update Favorite") }
            }
        }
    }

    private fun showTrafficCopyMenu(anchor: View, item: TrafficEntity) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(Menu.NONE, 1, 1, "Copy URL")
        popup.menu.add(Menu.NONE, 2, 2, "Copy Hostname")
        popup.menu.add(Menu.NONE, 3, 3, "Copy Connected IP")
        popup.menu.add(Menu.NONE, 4, 4, "Copy Request Headers")
        popup.menu.add(Menu.NONE, 5, 5, "Copy Response Headers")
        popup.menu.add(Menu.NONE, 6, 6, "Copy Request Body Preview")
        popup.menu.add(Menu.NONE, 7, 7, "Copy Response Body Preview")
        popup.menu.add(Menu.NONE, 8, 8, "Copy Metadata")
        popup.setOnMenuItemClickListener { selected ->
            val label: String
            val value: String
            when (selected.itemId) {
                1 -> { label = "KNI URL"; value = item.url }
                2 -> { label = "KNI Hostname"; value = item.hostname }
                3 -> { label = "KNI Connected IP"; value = item.connectedIp.orEmpty() }
                4 -> { label = "KNI Request Headers"; value = item.requestHeaders }
                5 -> { label = "KNI Response Headers"; value = item.responseHeaders }
                6 -> {
                    label = "KNI Request Body Preview"
                    value = previewText(item.requestBodyPreview, item.requestBodyTruncated)
                }
                7 -> {
                    label = "KNI Response Body Preview"
                    value = previewText(item.responseBodyPreview, item.responseBodyTruncated)
                }
                else -> {
                    label = "KNI Traffic Metadata"
                    value = buildString {
                        append("URL: ").append(item.url).append("\n")
                        append("Host: ").append(item.hostname).append("\n")
                        append("Connected IP: ").append(item.connectedIp.orEmpty()).append("\n")
                        append("Resolution: ").append(item.resolutionSource.orEmpty()).append("\n")
                        append("Protocol: ").append(item.protocol).append("\n")
                        append("Status: ").append(item.statusCode ?: "unknown").append("\n")
                        append("Bytes uploaded: ").append(item.bytesUploaded).append("\n")
                        append("Bytes downloaded: ").append(item.bytesDownloaded).append("\n")
                        append("Duration: ").append(item.durationMs).append(" ms")
                    }
                }
            }
            copyToClipboard(label, value)
            true
        }
        popup.show()
    }

    private fun copyToClipboard(label: String, value: String) {
        if (value.isBlank()) {
            toast("$label is empty")
            return
        }
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        toast("$label copied")
    }

    private fun confirmDeleteTraffic(item: TrafficEntity) {
        AlertDialog.Builder(this)
            .setTitle("Delete Traffic #${item.id}?")
            .setMessage("This removes only the local KNI history record. It does not affect the original network connection.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("DELETE") { _, _ -> deleteTraffic(item) }
            .show()
    }

    private fun deleteTraffic(item: TrafficEntity) {
        worker.execute {
            val result = runCatching {
                (application as KniApplication).database.trafficDao().deleteById(item.id)
            }
            runOnUiThread {
                result.onSuccess {
                    toast("Traffic record deleted locally")
                    refreshData()
                }.onFailure {
                    toast(it.message ?: "Could not delete traffic record")
                }
            }
        }
    }

    private fun canRepeatRequest(item: TrafficEntity): Boolean {
        if (item.method.equals("CONNECT", ignoreCase = true)) return false
        if (item.protocol != "HTTP/1.0" && item.protocol != "HTTP/1.1") return false
        if (!item.url.startsWith("http://", true) && !item.url.startsWith("https://", true)) return false
        val headers = item.requestHeaders.lowercase()
        if (headers.contains("transfer-encoding: chunked")) return false
        if (headers.contains("upgrade:") || headers.contains("connection: upgrade")) return false
        val contentType = item.requestHeaders.lineSequence()
            .drop(1)
            .firstOrNull { it.substringBefore(':').trim().equals("content-type", true) }
            ?.substringAfter(':')
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            .orEmpty()
        val textTypes = setOf(
            "application/json", "application/xml", "application/x-www-form-urlencoded",
            "application/graphql", "application/javascript",
        )
        if (contentType.isNotEmpty() && !contentType.startsWith("text/") && contentType !in textTypes) {
            return false
        }
        return item.requestHeaders.isNotBlank()
    }

    private fun composerHeaders(item: TrafficEntity): String {
        val managed = setOf(
            "host", "content-length", "transfer-encoding", "connection",
            "proxy-connection", "proxy-authorization", "keep-alive", "expect",
            "upgrade", "te", "trailer",
        )
        return item.requestHeaders.lineSequence()
            .drop(1)
            .map { it.trimEnd('\r') }
            .filter { line ->
                val colon = line.indexOf(':')
                colon > 0 && line.substring(0, colon).trim().lowercase() !in managed
            }
            .joinToString("\n")
    }

    private fun repeatTraffic(item: TrafficEntity) {
        if (item.requestBodyTruncated) {
            toast("Saved request body is truncated. Use REPEAT+ to review the available preview.")
            return
        }
        val draft = HttpRequestDraft(
            method = item.method,
            url = item.url,
            headers = composerHeaders(item),
            body = item.requestBodyPreview?.let { String(it, StandardCharsets.UTF_8) }.orEmpty(),
        )
        worker.execute {
            val result = runCatching { (application as KniApplication).httpRequestEngine.execute(draft) }
            runOnUiThread {
                result.onSuccess { showRepeatResult(it) }
                    .onFailure { toast(it.message ?: "Repeat request failed") }
                refreshData()
            }
        }
    }

    private fun openRepeatEditor(item: TrafficEntity) {
        val intent = Intent(this, RequestComposerActivity::class.java).apply {
            putExtra(RequestComposerActivity.EXTRA_METHOD, item.method)
            putExtra(RequestComposerActivity.EXTRA_URL, item.url)
            putExtra(RequestComposerActivity.EXTRA_HEADERS, composerHeaders(item))
            putExtra(
                RequestComposerActivity.EXTRA_BODY,
                item.requestBodyPreview?.let { String(it, StandardCharsets.UTF_8) }.orEmpty(),
            )
            putExtra(RequestComposerActivity.EXTRA_BODY_TRUNCATED, item.requestBodyTruncated)
        }
        startActivity(intent)
    }

    private fun showRepeatResult(result: com.khayali.kni.http.HttpRequestResult) {
        val summary = buildString {
            append(if (result.success) "Repeat completed" else "Repeat failed")
            result.statusCode?.let { append(" · HTTP ").append(it) }
            append("\nIP: ").append(result.connectedIp ?: "not connected")
            append("\nResolution: ").append(result.resolutionSource ?: "not resolved")
            append("\nUploaded: ").append(result.bytesUploaded).append(" bytes")
            append("\nDownloaded: ").append(result.bytesDownloaded).append(" bytes")
            append("\nDuration: ").append(result.durationMs).append(" ms")
            result.trafficId?.let { append("\nSaved as Traffic #").append(it) }
            result.error?.let { append("\nError: ").append(it) }
        }
        AlertDialog.Builder(this)
            .setTitle("KNI Repeat")
            .setMessage(summary)
            .setPositiveButton("CLOSE", null)
            .show()
    }

    private fun editTrafficRemark(item: TrafficEntity) {
        val editor = EditText(this).apply {
            setText(item.remark.orEmpty())
            setTextColor(WHITE)
            setHintTextColor(MUTED)
            hint = "Enter a local note for this traffic record"
            minLines = 2
            maxLines = 5
        }
        AlertDialog.Builder(this)
            .setTitle("Traffic #${item.id} Remark")
            .setView(editor)
            .setNegativeButton("CANCEL", null)
            .setNeutralButton("CLEAR") { _, _ -> saveTrafficRemark(item, null) }
            .setPositiveButton("SAVE") { _, _ ->
                saveTrafficRemark(item, editor.text.toString().trim().takeIf { it.isNotEmpty() })
            }
            .show()
    }

    private fun saveTrafficRemark(item: TrafficEntity, remark: String?) {
        worker.execute {
            val result = runCatching {
                (application as KniApplication).database.trafficDao()
                    .setRemark(item.id, remark)
            }
            runOnUiThread {
                result.onSuccess {
                    toast(if (remark == null) "Remark cleared" else "Remark saved locally")
                    refreshData()
                }.onFailure {
                    toast(it.message ?: "Could not save Remark")
                }
            }
        }
    }

    private fun showTrafficDetails(item: TrafficEntity) {
        startActivity(
            Intent(this, TrafficDetailActivity::class.java)
                .putExtra(TrafficDetailActivity.EXTRA_TRAFFIC_ID, item.id),
        )
    }

    private fun previewText(bytes: ByteArray?, truncated: Boolean): String {
        if (bytes == null || bytes.isEmpty()) return "(no captured body preview)"
        val text = String(bytes, StandardCharsets.UTF_8)
        return text + if (truncated) "\n[preview truncated at 10 KiB]" else ""
    }

    private fun edit(hintText: String, description: String): EditText {
        return EditText(this).apply {
            hint = KniText.tr(this@MainActivity, "$description · $hintText")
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
        text = KniText.tr(this@MainActivity, value)
        setTextColor(Color.BLACK)
        setBackgroundColor(GOLD)
        textSize = 12f
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
        text = KniText.tr(this@MainActivity, value)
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
        const val EXTRA_FAVORITES_ONLY = "kni_favorites_only"
        const val EXTRA_OPEN_SECTION = "kni_open_section"
        private const val REQUEST_NOTIFICATIONS = 4102
        private const val REQUEST_EXPORT_DATABASE = 4103
        private const val REQUEST_IMPORT_DATABASE = 4104
        private const val DARK = 0xFF101010.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
        private const val GREEN = 0xFF69C58A.toInt()
    }
}
