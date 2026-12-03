package com.khayali.kni.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.khayali.kni.KniApplication
import com.khayali.kni.db.DnsHistoryEntity
import com.khayali.kni.db.DnsProfileEntity
import com.khayali.kni.dns.DnsProfileProtocol
import com.khayali.kni.dns.DnsQueryResult
import com.khayali.kni.dns.DnsRecordType
import com.khayali.kni.dns.DnsResolution
import java.util.concurrent.Executors

class DnsConfigurationActivity : KniActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var profilesList: LinearLayout
    private lateinit var historyList: LinearLayout
    private lateinit var resultText: TextView
    private lateinit var nameInput: EditText
    private lateinit var protocolSpinner: Spinner
    private lateinit var serverInput: EditText
    private lateinit var portInput: EditText
    private lateinit var dohUrlInput: EditText
    private lateinit var tlsInput: EditText
    private lateinit var bootstrapInput: EditText
    private lateinit var timeoutInput: EditText
    private lateinit var retriesInput: EditText
    private lateinit var notesInput: EditText
    private lateinit var failoverCheck: CheckBox
    private lateinit var strictCheck: CheckBox
    private lateinit var dnssecCheck: CheckBox
    private lateinit var enabledCheck: CheckBox
    private lateinit var queryNameInput: EditText
    private lateinit var queryTypeSpinner: Spinner
    private var editingId: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        buildUi()
        refreshData()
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
        val scroll = ScrollView(this).apply { setBackgroundColor(DARK) }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LOCALE
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "config"))
        setContentView(page)

        root.addView(text("DNS CONFIGURATION CENTER", 21f, GOLD, true))
        root.addView(text(
            "DNS profiles used by KNI outbound Proxy requests only. Android Private DNS, Wi-Fi DNS and VPNIFY are not changed.",
            12f, MUTED,
        ))
        root.addView(spacer(12))

        section("PROFILE EDITOR")
        nameInput = edit("Name", "Profile name")
        protocolSpinner = spinner(DnsProfileProtocol.entries.map { it.label })
        serverInput = edit("1.1.1.1", "Server IP / hostname")
        portInput = edit("53 / 853 / 443", "Port")
        dohUrlInput = edit("https://resolver.example/dns-query", "DoH HTTPS URL")
        tlsInput = edit("resolver.example", "TLS hostname / SNI")
        bootstrapInput = edit("1.1.1.1, 1.0.0.1", "Bootstrap IPs (numeric only)")
        timeoutInput = edit("3000", "Timeout ms")
        retriesInput = edit("1", "Retries 0–5")
        notesInput = edit("Optional note", "Notes")
        listOf(
            nameInput, protocolSpinner, serverInput, portInput, dohUrlInput,
            tlsInput, bootstrapInput, timeoutInput, retriesInput, notesInput,
        ).forEach { root.addView(it) }

        failoverCheck = check("Fail over to next enabled resolver", true)
        strictCheck = check("Strict mode: never fall back to another profile", false)
        dnssecCheck = check("Request DNSSEC DO bit (AD is informational, not cryptographic validation)", false)
        enabledCheck = check("Profile enabled", true)
        root.addView(failoverCheck)
        root.addView(strictCheck)
        root.addView(dnssecCheck)
        root.addView(enabledCheck)
        val editorActions = row()
        editorActions.addView(button("SAVE / UPDATE") { saveProfile() }, weight())
        editorActions.addView(button("NEW") { clearEditor() }, weight())
        root.addView(editorActions)

        root.addView(spacer(14))
        section("PRIMARY / BACKUP PROFILES")
        status = text("Loading profiles…", 12f, MUTED)
        root.addView(status)
        root.addView(button("REFRESH") { refreshData() })
        profilesList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(profilesList)

        root.addView(spacer(16))
        section("DNS LOOKUP")
        queryNameInput = edit("example.com", "Domain")
        queryTypeSpinner = spinner(DnsRecordType.entries.map { it.label })
        root.addView(queryNameInput)
        root.addView(queryTypeSpinner)
        val queries = row()
        queries.addView(button("QUERY ACTIVE PROFILE") { runLookup(false) }, weight())
        queries.addView(button("RESOLVE A + AAAA") { runLookup(true) }, weight())
        root.addView(queries)
        resultText = text("No DNS query yet.", 12f, WHITE)
        resultText.setPadding(dp(8), dp(10), dp(8), dp(10))
        resultText.background = panelBackground()
        root.addView(resultText)

        root.addView(spacer(14))
        section("DNS HISTORY / CACHE")
        val cacheActions = row()
        cacheActions.addView(button("FLUSH CACHE") { flushCache() }, weight())
        cacheActions.addView(button("CLEAR HISTORY") { clearHistory() }, weight())
        root.addView(cacheActions)
        historyList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(historyList)

        root.addView(spacer(14))
        root.addView(text(
            "Available transports: System, UDP, TCP, DoT and DoH (RFC 8484). DoQ is hidden until a real QUIC transport is integrated. DNSSEC currently sends DO and records AD; signatures are not validated cryptographically.",
            11f, MUTED,
        ))
    }

    private fun refreshData() {
        if (!::profilesList.isInitialized) return
        worker.execute {
            val app = application as KniApplication
            val profiles = runCatching { app.dnsProfileEngine.list() }.getOrDefault(emptyList())
            val history = runCatching { app.dnsResolverEngine.recentHistory(60) }.getOrDefault(emptyList())
            val cache = runCatching { app.dnsResolverEngine.cacheSize() }.getOrDefault(0)
            runOnUiThread {
                val primary = profiles.firstOrNull { it.isPrimary }?.name ?: "None"
                val backup = profiles.firstOrNull { it.isBackup }?.name ?: "None"
                status.text = "Primary: $primary · Backup: $backup · Cache: $cache"
                showProfiles(profiles)
                showHistory(history)
            }
        }
    }

    private fun saveProfile() {
        val protocol = DnsProfileProtocol.entries.getOrNull(protocolSpinner.selectedItemPosition)
            ?: DnsProfileProtocol.SYSTEM
        val rawPort = portInput.text.toString().trim()
        val port = if (rawPort.isEmpty()) protocol.defaultPort else rawPort.toIntOrNull()
        if (port == null || (protocol != DnsProfileProtocol.SYSTEM && port !in 1..65535)) {
            toast("Invalid DNS port")
            return
        }
        val timeout = timeoutInput.text.toString().trim().toIntOrNull() ?: 3000
        val retries = retriesInput.text.toString().trim().toIntOrNull() ?: 1
        val id = editingId
        val name = nameInput.text.toString()
        val server = serverInput.text.toString()
        val url = dohUrlInput.text.toString()
        val tls = tlsInput.text.toString()
        val bootstrap = bootstrapInput.text.toString()
        val notes = notesInput.text.toString()
        val failover = failoverCheck.isChecked
        val strict = strictCheck.isChecked
        val dnssec = dnssecCheck.isChecked
        val enabled = enabledCheck.isChecked
        worker.execute {
            val result = runCatching {
                (application as KniApplication).dnsProfileEngine.save(
                    id, name, protocol, server, port, url, tls, bootstrap,
                    timeout, retries, failover, strict, dnssec, enabled, notes,
                )
            }
            runOnUiThread {
                result.onSuccess {
                    editingId = it
                    toast("DNS profile saved")
                    refreshData()
                }.onFailure { error -> toast(error.message ?: "Could not save profile") }
            }
        }
    }

    private fun clearEditor() {
        editingId = null
        nameInput.setText("")
        protocolSpinner.setSelection(0)
        serverInput.setText("")
        portInput.setText("")
        dohUrlInput.setText("")
        tlsInput.setText("")
        bootstrapInput.setText("")
        timeoutInput.setText("3000")
        retriesInput.setText("1")
        notesInput.setText("")
        failoverCheck.isChecked = true
        strictCheck.isChecked = false
        dnssecCheck.isChecked = false
        enabledCheck.isChecked = true
    }

    private fun editProfile(profile: DnsProfileEntity) {
        if (profile.builtIn) {
            toast("Built-in profile is protected. Duplicate it to customize.")
            return
        }
        editingId = profile.id
        nameInput.setText(profile.name)
        protocolSpinner.setSelection(
            DnsProfileProtocol.entries.indexOf(DnsProfileProtocol.fromValue(profile.protocol)).coerceAtLeast(0),
        )
        serverInput.setText(profile.serverAddress.orEmpty())
        portInput.setText(profile.port.toString())
        dohUrlInput.setText(profile.dohUrl.orEmpty())
        tlsInput.setText(profile.tlsHostname.orEmpty())
        bootstrapInput.setText(profile.bootstrapIps)
        timeoutInput.setText(profile.timeoutMs.toString())
        retriesInput.setText(profile.retries.toString())
        notesInput.setText(profile.notes.orEmpty())
        failoverCheck.isChecked = profile.failoverEnabled
        strictCheck.isChecked = profile.strictMode
        dnssecCheck.isChecked = profile.dnssecEnabled
        enabledCheck.isChecked = profile.enabled
        nameInput.requestFocus()
    }

    private fun showProfiles(profiles: List<DnsProfileEntity>) {
        profilesList.removeAllViews()
        profiles.forEach { profile ->
            val summary = buildString {
                append(profile.name).append(" · ").append(profile.protocol)
                append(" · ").append(if (profile.enabled) "ON" else "OFF")
                if (profile.isPrimary) append(" · PRIMARY")
                if (profile.isBackup) append(" · BACKUP")
                append("\nServer: ").append(profile.serverAddress ?: profile.dohUrl ?: "Android System DNS")
                append(":").append(profile.port)
                if (profile.tlsHostname != null) append("\nTLS/SNI: ").append(profile.tlsHostname)
                if (profile.bootstrapIps.isNotBlank()) append("\nBootstrap: ").append(profile.bootstrapIps)
                append("\nTimeout ").append(profile.timeoutMs).append(" ms · retries ").append(profile.retries)
                append(" · strict ").append(if (profile.strictMode) "ON" else "OFF")
                append(" · failover ").append(if (profile.failoverEnabled) "ON" else "OFF")
                append("\nTest: ").append(profile.lastStatus)
                profile.lastError?.let { append(" · ").append(it) }
                profile.notes?.let { append("\n").append(it) }
            }
            profilesList.addView(text(summary, 11f, WHITE).apply {
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = panelBackground()
            })
            val row1 = row()
            row1.addView(button(if (profile.isPrimary) "PRIMARY ✓" else "PRIMARY") {
                profileAction(profile.id, "primary")
            }, weight())
            row1.addView(button(if (profile.isBackup) "BACKUP ✓" else "BACKUP") {
                profileAction(profile.id, "backup")
            }, weight())
            row1.addView(button("TEST") { testProfile(profile.id) }, weight())
            profilesList.addView(row1)

            val row2 = row()
            row2.addView(button(if (profile.enabled) "DISABLE" else "ENABLE") {
                profileAction(profile.id, "toggle")
            }, weight())
            row2.addView(button("EDIT") { editProfile(profile) }, weight())
            row2.addView(button("DUPLICATE") { profileAction(profile.id, "duplicate") }, weight())
            row2.addView(button("DELETE") { confirmDelete(profile) }, weight())
            profilesList.addView(row2)
            profilesList.addView(divider())
        }
        if (profiles.isEmpty()) profilesList.addView(text("No DNS profiles.", 12f, MUTED))
    }

    private fun profileAction(id: Long, action: String) {
        worker.execute {
            val result = runCatching {
                val engine = (application as KniApplication).dnsProfileEngine
                when (action) {
                    "primary" -> engine.setPrimary(id)
                    "backup" -> engine.setBackup(id)
                    "toggle" -> {
                        val item = engine.list().first { it.id == id }
                        engine.setEnabled(id, !item.enabled)
                    }
                    "duplicate" -> {
                        engine.duplicate(id)
                        true
                    }
                    else -> false
                }
            }
            runOnUiThread {
                result.onSuccess { toast("DNS profile updated"); refreshData() }
                    .onFailure { error -> toast(error.message ?: "DNS profile action failed") }
            }
        }
    }

    private fun confirmDelete(profile: DnsProfileEntity) {
        AlertDialog.Builder(this)
            .setTitle("Delete DNS profile?")
            .setMessage("Delete " + profile.name + "? Built-in profiles are protected.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("DELETE") { _, _ ->
                worker.execute {
                    val result = runCatching {
                        (application as KniApplication).dnsProfileEngine.delete(profile.id)
                    }
                    runOnUiThread {
                        result.onSuccess { toast("Profile deleted"); refreshData() }
                            .onFailure { error -> toast(error.message ?: "Could not delete profile") }
                    }
                }
            }
            .show()
    }

    private fun testProfile(id: Long) {
        worker.execute {
            val result = runCatching { (application as KniApplication).dnsResolverEngine.testProfile(id) }
            runOnUiThread {
                result.onSuccess { showResult(it) }
                    .onFailure { error -> resultText.text = "PROFILE TEST FAILED\n" + error.message }
                refreshData()
            }
        }
    }

    private fun runLookup(addressOnly: Boolean) {
        val name = queryNameInput.text.toString()
        val type = DnsRecordType.entries.getOrNull(queryTypeSpinner.selectedItemPosition)?.code
            ?: DnsRecordType.A.code
        worker.execute {
            val result = runCatching {
                val engine = (application as KniApplication).dnsResolverEngine
                if (addressOnly) engine.resolveAddresses(name, 443) else engine.query(name, type)
            }
            runOnUiThread {
                result.onSuccess { value ->
                    when (value) {
                        is DnsQueryResult -> showResult(value)
                        is DnsResolution -> resultText.text = buildString {
                            append(value.hostname).append("\n")
                            append(value.addresses.joinToString("\n"))
                            append("\nSource: ").append(value.source)
                            append("\nProfile: ").append(value.profileName)
                            append("\nTransport: ").append(value.transport)
                            append("\n").append(value.reason)
                        }
                    }
                }.onFailure { error -> resultText.text = "DNS LOOKUP FAILED\n" + error.message }
                refreshData()
            }
        }
    }

    private fun showResult(result: DnsQueryResult) {
        resultText.text = buildString {
            append(result.queryName).append(" ").append(DnsRecordType.displayName(result.queryType))
            append("\nRCODE: ").append(responseCode(result.responseCode))
            append("\nProfile: ").append(result.profileName)
            append("\nTransport: ").append(result.transport)
            append("\nResolver: ").append(result.resolverAddress)
            append("\nElapsed: ").append(result.elapsedMs).append(" ms")
            append("\nCache: ").append(if (result.cacheHit) "HIT" else "MISS")
            append("\nDNSSEC: ").append(result.validationStatus)
            append("\nTTL: ").append(result.ttlSeconds ?: "not supplied")
            append("\n\n").append(result.formattedAnswers().ifBlank { "(no answer records)" })
        }
    }

    private fun responseCode(code: Int): String = when (code) {
        0 -> "NOERROR"; 1 -> "FORMERR"; 2 -> "SERVFAIL"; 3 -> "NXDOMAIN"
        4 -> "NOTIMP"; 5 -> "REFUSED"; else -> "RCODE " + code
    }

    private fun flushCache() {
        worker.execute {
            val result = runCatching { (application as KniApplication).dnsResolverEngine.flushCache() }
            runOnUiThread {
                result.onSuccess { toast("Cache flushed: " + it + " entries") }
                    .onFailure { error -> toast(error.message ?: "Cache flush failed") }
                refreshData()
            }
        }
    }

    private fun clearHistory() {
        AlertDialog.Builder(this)
            .setTitle("Clear DNS history?")
            .setMessage("All local DNS query history rows will be deleted.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CLEAR") { _, _ ->
                worker.execute {
                    (application as KniApplication).dnsResolverEngine.clearHistory()
                    runOnUiThread { toast("DNS history cleared"); refreshData() }
                }
            }
            .show()
    }

    private fun showHistory(items: List<DnsHistoryEntity>) {
        historyList.removeAllViews()
        if (items.isEmpty()) {
            historyList.addView(text("No DNS queries yet.", 12f, MUTED))
            return
        }
        items.forEach { item ->
            val value = buildString {
                append(item.queryName).append(" ").append(DnsRecordType.displayName(item.queryType))
                append(" · ").append(item.responseCode?.let { responseCode(it) } ?: "FAILED")
                append("\n").append(item.profileName).append(" · ").append(item.transport)
                append(" · ").append(item.elapsedMs).append(" ms")
                if (item.cacheHit) append(" · CACHE")
                append("\n").append(item.responseText.ifBlank { item.failureReason ?: "No answer" })
            }
            historyList.addView(text(value, 11f, MUTED).apply {
                setPadding(dp(6), dp(7), dp(6), dp(7))
                setOnClickListener {
                    queryNameInput.setText(item.queryName)
                    val index = DnsRecordType.entries.indexOfFirst { it.code == item.queryType }
                    if (index >= 0) queryTypeSpinner.setSelection(index)
                }
            })
            historyList.addView(divider())
        }
    }

    private fun spinner(items: List<String>) = Spinner(this).apply {
        adapter = ArrayAdapter(
            this@DnsConfigurationActivity,
            android.R.layout.simple_spinner_dropdown_item,
            items,
        )
        background = panelBackground()
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48),
        ).apply { bottomMargin = dp(7) }
    }

    private fun edit(example: String, label: String) = EditText(this).apply {
        hint = KniText.tr(this@DnsConfigurationActivity, label) + " · " + example
        setHintTextColor(MUTED)
        setTextColor(WHITE)
        textSize = 13f
        setSingleLine(true)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = panelBackground()
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(46),
        ).apply { bottomMargin = dp(7) }
    }

    private fun check(label: String, checked: Boolean) = CheckBox(this).apply {
        text = KniText.tr(this@DnsConfigurationActivity, label)
        setTextColor(WHITE)
        buttonTintList = android.content.res.ColorStateList.valueOf(GOLD)
        isChecked = checked
    }

    private fun section(label: String) {
        root.addView(text(label, 13f, GOLD, true))
        root.addView(spacer(5))
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = KniText.tr(this@DnsConfigurationActivity, value)
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
        }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = KniText.tr(this@DnsConfigurationActivity, label)
        textSize = 10f
        isAllCaps = false
        setTextColor(Color.BLACK)
        setBackgroundColor(GOLD)
        setOnClickListener { action() }
    }

    private fun row() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun weight() = LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
    ).apply { marginEnd = dp(4) }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(Color.rgb(55, 55, 55))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(1),
        ).apply { topMargin = dp(5); bottomMargin = dp(5) }
    }

    private fun spacer(height: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun panelBackground() = android.graphics.drawable.GradientDrawable().apply {
        setColor(Color.rgb(31, 31, 31))
        cornerRadius = dp(7).toFloat()
        setStroke(dp(1), Color.rgb(65, 65, 65))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = Toast.makeText(this, KniText.tr(this, message), Toast.LENGTH_SHORT).show()

    companion object {
        private const val DARK = 0xFF101010.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
    }
}
