package com.khayali.kni.ui

import android.app.AlertDialog
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.khayali.kni.BuildConfig
import com.khayali.kni.service.ProxyForegroundService
import com.khayali.kni.shizuku.IProxySettingsUserService
import com.khayali.kni.shizuku.ProxySettingsUserService
import rikka.shizuku.Shizuku
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Optional Android global HTTP proxy integration, explicitly enabled through Shizuku. */
class ProxyRoutingActivity : KniActivity() {
    private lateinit var root: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var resultText: TextView
    private lateinit var exclusionsInput: EditText

    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private var remoteService: IProxySettingsUserService? = null
    private var serviceBound = false
    private var pendingOperation: String? = null
    private var pendingExclusions = ""
    private var restoreThenStopPending = false

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, ProxySettingsUserService::class.java.name),
        )
            .daemon(false)
            .processNameSuffix("proxysettings")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { refreshState() }
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread {
            remoteService = null
            serviceBound = false
            if (::statusText.isInitialized) {
                statusText.text = KniText.tr(this, "Start Shizuku and grant KNI Shizuku permission, then try again.")
            }
            refreshState()
        }
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_SHIZUKU_PERMISSION) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) bindUserService()
            else showResult("Shizuku permission was denied.")
        }
    }

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            remoteService = IProxySettingsUserService.Stub.asInterface(binder)
            serviceBound = true
            runPendingOperation()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            remoteService = null
            serviceBound = false
            runOnUiThread { refreshState() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        buildUi()
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        refreshState()
        if (intent.getBooleanExtra(EXTRA_STOP_AFTER_RESTORE, false)) {
            root.post { confirmRestoreAndStop() }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        if (serviceBound) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, userServiceConnection, true) }
        }
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(DARK)
        }
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "settings"))
        setContentView(page)

        root.addView(text("GLOBAL HTTP PROXY", 23f, GOLD, true))
        root.addView(text("Optional Shizuku integration · preserves KNI normal Android routing", 12f, MUTED))
        root.addView(text(
            "GLOBAL HTTP PROXY ONLY CAPTURES APPLICATIONS THAT HONOR ANDROID’S SYSTEM PROXY. It handles HTTP and HTTPS CONNECT. It does not redirect arbitrary UDP, QUIC, native sockets or apps that ignore the global proxy. SOCKS5 TCP/UDP must be configured in each compatible app.",
            12f, WHITE,
        ).apply { setPadding(0, dp(12), 0, dp(12)) })
        root.addView(text(
            "VPNIFY must include the KNI app in its routed-app list for KNI upstream connections to use its U.S. tunnel. This screen does not change VPNIFY.",
            12f, MUTED,
        ).apply { setPadding(0, 0, 0, dp(12)) })

        section(root, "PROXY SERVICE")
        statusText = text("Checking proxy and Shizuku state…", 12f, WHITE)
        root.addView(statusText)

        section(root, "EXCLUSIONS")
        exclusionsInput = edit("Excluded hosts (comma-separated)")
        root.addView(exclusionsInput)
        root.addView(text(
            "These are hostname exclusions for Android's global HTTP proxy, not application/package filters. Leave blank to proxy all eligible hosts.",
            11f, MUTED,
        ))

        root.addView(button("APPLY GLOBAL HTTP PROXY") { confirmApply() })
        root.addView(button("RESTORE PREVIOUS PROXY") { confirmRestore() })
        resultText = text("No action performed.", 12f, MUTED)
        resultText.setPadding(dp(10), dp(12), dp(10), dp(12))
        root.addView(resultText)
    }

    private fun confirmApply() {
        val exclusions = exclusionsInput.text.toString().trim()
        if (exclusions.length > MAX_EXCLUSIONS_LENGTH ||
            exclusions.contains("\n") || exclusions.contains("\r") || exclusions.indexOf(0.toChar()) >= 0
        ) {
            showResult("Exclusion list is invalid or too long.")
            return
        }
        if (!isProxyServiceRunning()) {
            showResult(KniText.tr(this, "Start Proxy Mode first from the Requests screen."))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(KniText.tr(this, "Apply the Android global HTTP proxy?"))
            .setMessage(KniText.tr(this, "This changes Android’s global HTTP proxy to 127.0.0.1:8080. Only apps that honor the global proxy are routed. Your previous proxy settings will be saved for restoration."))
            .setNegativeButton(KniText.tr(this, "CANCEL"), null)
            .setPositiveButton(KniText.tr(this, "Apply")) { _, _ ->
                pendingExclusions = exclusions
                requestShizuku(OP_APPLY)
            }
            .show()
    }

    private fun confirmRestore() {
        if (!hasSavedSnapshot()) {
            showResult(KniText.tr(this, "No saved proxy settings are available."))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(KniText.tr(this, "Restore the previous Android proxy settings?"))
            .setNegativeButton(KniText.tr(this, "CANCEL"), null)
            .setPositiveButton(KniText.tr(this, "RESTORE PREVIOUS PROXY")) { _, _ ->
                restoreThenStopPending = false
                requestShizuku(OP_RESTORE)
            }
            .show()
    }

    private fun confirmRestoreAndStop() {
        if (!hasSavedSnapshot()) {
            stopProxyServiceAndFinish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(KniText.tr(this, "Restore the previous Android proxy settings?"))
            .setMessage("KNI must restore the saved system proxy before stopping its local listener.")
            .setNegativeButton(KniText.tr(this, "CANCEL")) { _, _ -> finish() }
            .setPositiveButton("RESTORE AND STOP KNI PROXY") { _, _ ->
                restoreThenStopPending = true
                requestShizuku(OP_RESTORE_AND_STOP)
            }
            .show()
    }

    private fun requestShizuku(operation: String) {
        if (!Shizuku.pingBinder()) {
            showResult(KniText.tr(this, "Start Shizuku and grant KNI Shizuku permission, then try again."))
            return
        }
        try {
            if (Shizuku.isPreV11() || Shizuku.getVersion() < MIN_SHIZUKU_VERSION) {
                showResult("Shizuku API 12 or later is required for the KNI settings service.")
                return
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                pendingOperation = operation
                Shizuku.requestPermission(REQUEST_SHIZUKU_PERMISSION)
                showResult("Waiting for Shizuku permission…")
                return
            }
            pendingOperation = operation
            if (remoteService != null) runPendingOperation() else bindUserService()
        } catch (error: Throwable) {
            showResult("Shizuku error: " + (error.message ?: error.javaClass.simpleName))
        }
    }

    private fun bindUserService() {
        if (remoteService != null) {
            runPendingOperation()
            return
        }
        if (serviceBound) return
        serviceBound = true
        try {
            Shizuku.bindUserService(userServiceArgs, userServiceConnection)
            showResult("Connecting to the Shizuku settings service…")
        } catch (error: Throwable) {
            serviceBound = false
            showResult("Could not start the Shizuku settings service: " + (error.message ?: error.javaClass.simpleName))
        }
    }

    private fun runPendingOperation() {
        val operation = pendingOperation ?: return
        val service = remoteService ?: return
        pendingOperation = null
        worker.execute {
            try {
                val result = when (operation) {
                    OP_APPLY -> applyGlobalProxy(service, pendingExclusions)
                    OP_RESTORE, OP_RESTORE_AND_STOP -> restoreGlobalProxy(service, force = false)
                    OP_RESTORE_FORCE, OP_RESTORE_FORCE_STOP -> restoreGlobalProxy(service, force = true)
                    else -> "Unknown proxy operation."
                }
                showResult(result)
                if (operation == OP_RESTORE_AND_STOP || operation == OP_RESTORE_FORCE_STOP) {
                    runOnUiThread { stopProxyServiceAndFinish() }
                }
            } catch (error: Throwable) {
                if (error.message == RESTORE_CONFLICT) {
                    runOnUiThread { confirmForceRestore() }
                } else {
                    showResult("ERROR: " + (error.message ?: error.javaClass.simpleName))
                }
            }
        }
    }

    private fun confirmForceRestore() {
        AlertDialog.Builder(this)
            .setTitle("System proxy changed outside KNI")
            .setMessage(KniText.tr(this, "The system proxy no longer points to KNI. Restoring the saved values may overwrite a change made outside KNI. Restore them anyway?"))
            .setNegativeButton(KniText.tr(this, "CANCEL"), null)
            .setPositiveButton(KniText.tr(this, "Restore anyway")) { _, _ ->
                requestShizuku(if (restoreThenStopPending) OP_RESTORE_FORCE_STOP else OP_RESTORE_FORCE)
            }
            .show()
    }

    private fun applyGlobalProxy(service: IProxySettingsUserService, exclusions: String): String {
        val prefs = backupPreferences()
        val current = readProxySettings(service)
        if (prefs.getBoolean(ProxyRoutingState.KEY_HAS_SNAPSHOT, false)) {
            if (isKniProxy(current)) return KniText.tr(this, "KNI global proxy is already active.")
            throw IllegalStateException(KniText.tr(this, "A saved proxy backup already exists. Restore it before applying again."))
        }

        saveSnapshot(prefs, current)
        try {
            service.putGlobal(KEY_GLOBAL_PAC, "")
            service.putGlobal(KEY_GLOBAL_HOST, LOOPBACK_HOST)
            service.putGlobal(KEY_GLOBAL_PORT, HTTP_PROXY_PORT.toString())
            service.putGlobal(KEY_GLOBAL_EXCLUSIONS, exclusions)
            service.deleteGlobal(KEY_LEGACY_HTTP_PROXY)
            val verified = readProxySettings(service)
            if (!isKniProxy(verified) || verified[KEY_GLOBAL_EXCLUSIONS] != exclusions) {
                throw IllegalStateException("Android did not retain the expected global proxy values.")
            }
            return KniText.tr(this, "Global proxy applied. Verify HTTP and SOCKS5 egress in Network Diagnostics while VPNIFY is connected.")
        } catch (error: Throwable) {
            val rollback = runCatching { restoreSnapshotValues(service, current) }
            if (rollback.isSuccess) clearSnapshot(prefs)
            val suffix = if (rollback.isSuccess) "Previous settings were restored." else "Rollback failed; the saved backup remains available."
            throw IllegalStateException((error.message ?: error.javaClass.simpleName) + ". " + suffix, error)
        }
    }

    private fun restoreGlobalProxy(service: IProxySettingsUserService, force: Boolean): String {
        val prefs = backupPreferences()
        if (!prefs.getBoolean(ProxyRoutingState.KEY_HAS_SNAPSHOT, false)) {
            return KniText.tr(this, "No saved proxy settings are available.")
        }
        val current = readProxySettings(service)
        if (!force && !isKniProxy(current)) throw IllegalStateException(RESTORE_CONFLICT)
        val snapshot = loadSnapshot(prefs)
        restoreSnapshotValues(service, snapshot)
        val verified = readProxySettings(service)
        if (verified != snapshot) {
            throw IllegalStateException("Restored proxy settings do not match the saved snapshot; the backup was kept.")
        }
        clearSnapshot(prefs)
        return KniText.tr(this, "Previous proxy settings restored.")
    }

    private fun readProxySettings(service: IProxySettingsUserService): Map<String, String> =
        PROXY_SETTING_KEYS.associateWith { key -> service.getGlobal(key) }

    private fun saveSnapshot(prefs: android.content.SharedPreferences, snapshot: Map<String, String>) {
        val editor = prefs.edit().putBoolean(ProxyRoutingState.KEY_HAS_SNAPSHOT, true)
        PROXY_SETTING_KEYS.forEach { key -> editor.putString(snapshotKey(key), snapshot[key] ?: NULL_VALUE) }
        if (!editor.commit()) throw IllegalStateException("Could not persist the previous proxy settings snapshot.")
    }

    private fun loadSnapshot(prefs: android.content.SharedPreferences): Map<String, String> =
        PROXY_SETTING_KEYS.associateWith { key -> prefs.getString(snapshotKey(key), NULL_VALUE) ?: NULL_VALUE }

    private fun restoreSnapshotValues(service: IProxySettingsUserService, snapshot: Map<String, String>) {
        val restoreOrder = PROXY_SETTING_KEYS.filter { it != KEY_LEGACY_HTTP_PROXY } + KEY_LEGACY_HTTP_PROXY
        restoreOrder.forEach { key ->
            val value = snapshot[key] ?: NULL_VALUE
            if (value == NULL_VALUE) service.deleteGlobal(key) else service.putGlobal(key, value)
        }
    }

    private fun clearSnapshot(prefs: android.content.SharedPreferences) {
        val editor = prefs.edit().remove(ProxyRoutingState.KEY_HAS_SNAPSHOT)
        PROXY_SETTING_KEYS.forEach { key -> editor.remove(snapshotKey(key)) }
        if (!editor.commit()) throw IllegalStateException("Proxy settings were restored but the local snapshot could not be cleared.")
    }

    private fun snapshotKey(key: String) = "saved_" + key

    private fun isKniProxy(values: Map<String, String>): Boolean =
        values[KEY_GLOBAL_HOST] == LOOPBACK_HOST &&
            values[KEY_GLOBAL_PORT] == HTTP_PROXY_PORT.toString() &&
            values[KEY_GLOBAL_PAC].orEmpty() in setOf("", NULL_VALUE) &&
            values[KEY_LEGACY_HTTP_PROXY].orEmpty() in setOf("", NULL_VALUE)

    private fun backupPreferences() = getSharedPreferences(ProxyRoutingState.PREFERENCES, MODE_PRIVATE)
    private fun hasSavedSnapshot() = backupPreferences().getBoolean(ProxyRoutingState.KEY_HAS_SNAPSHOT, false)

    private fun isProxyServiceRunning() = getSharedPreferences(
        ProxyForegroundService.PREFS,
        MODE_PRIVATE,
    ).getBoolean(ProxyForegroundService.KEY_RUNNING, false)

    private fun stopProxyServiceAndFinish() {
        try {
            startService(
                android.content.Intent(this, ProxyForegroundService::class.java)
                    .setAction(ProxyForegroundService.ACTION_STOP),
            )
            Toast.makeText(this, "System proxy restored; stopping KNI Proxy.", Toast.LENGTH_SHORT).show()
            finish()
        } catch (error: Exception) {
            showResult("System proxy restored, but KNI Proxy stop failed: " + (error.message ?: error.javaClass.simpleName))
        }
    }

    private fun refreshState() {
        if (!::statusText.isInitialized) return
        val proxyRunning = isProxyServiceRunning()
        val backup = hasSavedSnapshot()
        val shizuku = when {
            !Shizuku.pingBinder() -> "Unavailable"
            runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false) -> "Connected · permission granted"
            else -> "Connected · permission required"
        }
        statusText.text = "KNI Proxy: " + (if (proxyRunning) "RUNNING" else "STOPPED") +
            "\nShizuku: " + shizuku + "\n" +
            (if (backup && proxyRunning) "Proxy settings backup exists" else if (backup) "Proxy backup exists; listener is stopped — restore now to recover routing" else "No proxy backup")
    }

    private fun showResult(message: String) {
        runOnUiThread {
            if (::resultText.isInitialized) resultText.text = message
            refreshState()
        }
    }

    private fun section(root: LinearLayout, label: String) {
        root.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(14)) })
        root.addView(text(label, 11f, GOLD, true))
    }

    private fun edit(hint: String) = EditText(this).apply {
        this.hint = KniText.tr(this@ProxyRoutingActivity, hint)
        setTextColor(WHITE)
        setHintTextColor(MUTED)
        textSize = 13f
        setSingleLine(true)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(CARD)
            cornerRadius = dp(8).toFloat()
            setStroke(dp(1), EDGE)
        }
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }
    }

    private fun button(label: String, click: () -> Unit) = android.widget.Button(this).apply {
        text = KniText.tr(this@ProxyRoutingActivity, label)
        isAllCaps = false
        setTextColor(Color.BLACK)
        setBackgroundColor(GOLD)
        setOnClickListener { click() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = KniText.tr(this@ProxyRoutingActivity, value)
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
        }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_STOP_AFTER_RESTORE = "kni_stop_proxy_after_system_restore"

        private const val DARK = 0xFF101010.toInt()
        private const val CARD = 0xFF1B1B1B.toInt()
        private const val EDGE = 0xFF353535.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()

        private const val REQUEST_SHIZUKU_PERMISSION = 4_801
        private const val MIN_SHIZUKU_VERSION = 12
        private const val HTTP_PROXY_PORT = 8080
        private const val LOOPBACK_HOST = "127.0.0.1"
        private const val NULL_VALUE = ProxySettingsUserService.NULL_VALUE
        private const val RESTORE_CONFLICT = "__KNI_RESTORE_CONFLICT__"
        private const val OP_APPLY = "APPLY"
        private const val OP_RESTORE = "RESTORE"
        private const val OP_RESTORE_AND_STOP = "RESTORE_AND_STOP"
        private const val OP_RESTORE_FORCE = "RESTORE_FORCE"
        private const val OP_RESTORE_FORCE_STOP = "RESTORE_FORCE_STOP"
        private const val MAX_EXCLUSIONS_LENGTH = 512

        private const val KEY_LEGACY_HTTP_PROXY = "http_proxy"
        private const val KEY_GLOBAL_HOST = "global_http_proxy_host"
        private const val KEY_GLOBAL_PORT = "global_http_proxy_port"
        private const val KEY_GLOBAL_EXCLUSIONS = "global_http_proxy_exclusion_list"
        private const val KEY_GLOBAL_PAC = "global_proxy_pac_url"
        private val PROXY_SETTING_KEYS = listOf(
            KEY_LEGACY_HTTP_PROXY,
            KEY_GLOBAL_HOST,
            KEY_GLOBAL_PORT,
            KEY_GLOBAL_EXCLUSIONS,
            KEY_GLOBAL_PAC,
        )
    }
}
