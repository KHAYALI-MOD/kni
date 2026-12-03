package com.khayali.kni.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileInputStream
import androidx.core.content.ContextCompat
import com.khayali.kni.service.VpnCaptureService

class VpnCaptureActivity : KniActivity() {
    private data class LaunchableApp(val label: String, val packageName: String)

    private val selectedPackages = linkedSetOf<String>()
    private var apps: List<LaunchableApp> = emptyList()
    private lateinit var root: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var selectionText: TextView
    private lateinit var pcapCheckBox: CheckBox
    private lateinit var exportPcapButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedPackages += getSharedPreferences(VpnCaptureService.PREFS, MODE_PRIVATE)
            .getStringSet(KEY_SELECTED_APPS, emptySet())
            .orEmpty()
        apps = loadLaunchableApps()
        buildUi()
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::statusText.isInitialized) refreshStatus()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101010.toInt())
        }
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = ViewGroup.LAYOUT_DIRECTION_LOCALE
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "config"))
        setContentView(page)

        root.addView(text("VPN CAPTURE MODE", 23f, true))
        root.addView(text("Separate Android VPN mode · Phase 4B PCAP", 14f, false))
        root.addView(spacer(14))
        root.addView(text(
            "IMPORTANT: Android normally allows one active VPN per user/profile. Starting KNI VPN Capture replaces the active VPN service, including VPNIFY. KNI does not modify VPNIFY settings and cannot promise simultaneous operation. Stopping KNI does not guarantee that Android automatically reconnects the previous VPN.",
            14f,
            false,
        ))
        root.addView(spacer(12))
        root.addView(text(
            "VPN Capture currently records TCP/UDP L4 flow metadata and bounded payload previews. Optional native PCAP records raw IPv4/IPv6 packets at the TUN boundary in both directions. Per-flow app attribution and TLS decryption/HTTP parsing are not included yet.",
            13f,
            false,
        ))
        root.addView(spacer(18))

        statusText = text("Checking capture state…", 15f, true)
        root.addView(statusText)

        selectionText = text("", 13f, false)
        root.addView(selectionText)
        root.addView(button("CHOOSE APPS") { chooseApps() })
        root.addView(spacer(8))

        val preferences = getSharedPreferences(VpnCaptureService.PREFS, MODE_PRIVATE)
        pcapCheckBox = CheckBox(this).apply {
            text = KniText.tr(this@VpnCaptureActivity, "Record raw IPv4/IPv6 packets to PCAP (maximum 128 MiB)")
            isChecked = preferences.getBoolean(VpnCaptureService.KEY_PCAP_ENABLED, false)
            setOnCheckedChangeListener { _, checked ->
                preferences.edit().putBoolean(VpnCaptureService.KEY_PCAP_ENABLED, checked).apply()
            }
        }
        root.addView(pcapCheckBox)
        root.addView(text(
            "PCAP is captured at the native TUN input/output boundary before TCP/UDP flows are reconstructed. It contains raw IP packets, not decrypted HTTPS payloads.",
            12f,
            false,
        ))
        exportPcapButton = button("EXPORT LAST PCAP") { exportLastPcap() }
        root.addView(exportPcapButton)
        root.addView(spacer(8))
        root.addView(button("START VPN CAPTURE") { confirmStart() })
        root.addView(button("STOP KNI VPN CAPTURE") { stopCapture() })
        root.addView(button("REFRESH STATUS") { refreshStatus() })
    }

    private fun chooseApps() {
        if (apps.isEmpty()) {
            toast("No launchable applications were found")
            return
        }
        val labels = apps.map { "${it.label}  ·  ${it.packageName}" }.toTypedArray()
        val checked = apps.map { it.packageName in selectedPackages }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle(KniText.tr(this, "Capture only selected apps"))
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                val selectedPackage = apps[which].packageName
                if (isChecked) selectedPackages.add(selectedPackage) else selectedPackages.remove(selectedPackage)
                persistSelection()
                updateSelectionText()
            }
            .setPositiveButton(KniText.tr(this, "DONE"), null)
            .setNeutralButton(KniText.tr(this, "CLEAR — ALL APPS")) { _, _ ->
                selectedPackages.clear()
                persistSelection()
                updateSelectionText()
            }
            .show()
    }

    private fun confirmStart() {
        val mode = if (selectedPackages.isEmpty()) {
            "All applications except KNI"
        } else {
            "${selectedPackages.size} selected application(s)"
        }
        val warning = text(
            "$mode will be routed into KNI's VPN interface. Android will replace the active VPN service, including VPNIFY, if one is running. Because KNI must protect and bind its own upstream sockets to the non-VPN physical network to avoid a TUN loop, captured traffic will leave through that physical network and will NOT pass through VPNIFY. VPNIFY settings are not edited, but its tunnel will no longer protect this KNI capture session. Use Proxy Mode instead when you need KNI traffic to remain routed through VPNIFY.",
            14f,
            false,
        )
        val acknowledgment = CheckBox(this).apply {
            text = "I understand that starting KNI Capture replaces the active VPN and uses the physical network for upstream traffic."
            isChecked = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(warning)
            addView(acknowledgment)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(KniText.tr(this, "Start KNI VPN Capture?"))
            .setView(content)
            .setNegativeButton(KniText.tr(this, "CANCEL"), null)
            .setPositiveButton(KniText.tr(this, "I UNDERSTAND — CONTINUE"), null)
            .create()
        dialog.setOnShowListener {
            val continueButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            continueButton.isEnabled = false
            acknowledgment.setOnCheckedChangeListener { _, checked ->
                continueButton.isEnabled = checked
            }
            continueButton.setOnClickListener {
                dialog.dismiss()
                authorizeAndStart()
            }
        }
        dialog.show()
    }

    private fun authorizeAndStart() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            toast("Grant notifications, then tap START VPN CAPTURE again")
            return
        }

        val permissionIntent = VpnService.prepare(this)
        if (permissionIntent != null) {
            startActivityForResult(permissionIntent, REQUEST_VPN_PERMISSION)
        } else {
            startVpnService()
        }
    }

    private fun startVpnService() {
        val intent = Intent(this, VpnCaptureService::class.java).apply {
            putStringArrayListExtra(
                VpnCaptureService.EXTRA_ALLOWED_PACKAGES,
                ArrayList(selectedPackages),
            )
            putExtra(VpnCaptureService.EXTRA_CAPTURE_PCAP, pcapCheckBox.isChecked)
        }
        try {
            ContextCompat.startForegroundService(this, intent)
            toast("KNI VPN Capture is starting")
        } catch (error: Exception) {
            toast(error.message ?: "Could not start KNI VPN Capture")
        }
    }

    private fun stopCapture() {
        startService(
            Intent(this, VpnCaptureService::class.java)
                .setAction(VpnCaptureService.ACTION_STOP),
        )
        toast("Stop requested")
        statusText.postDelayed({ refreshStatus() }, 500)
    }

    private fun refreshStatus() {
        if (!::statusText.isInitialized) return
        val prefs = getSharedPreferences(VpnCaptureService.PREFS, MODE_PRIVATE)
        val running = prefs.getBoolean(VpnCaptureService.KEY_RUNNING, false)
        val error = prefs.getString(VpnCaptureService.KEY_ERROR, null)
        val mode = prefs.getString(VpnCaptureService.KEY_MODE, null)
        val pcapEnabled = prefs.getBoolean(VpnCaptureService.KEY_PCAP_ENABLED, false)
        val pcapPath = prefs.getString(VpnCaptureService.KEY_PCAP_PATH, null)
        val pcapFile = pcapPath?.let(::File)
        val pcapReady = pcapFile?.isFile == true && pcapFile.length() > 24L
        statusText.text = when {
            running -> "STATUS: RUNNING · ${mode ?: "VPN capture"}\nKNI currently owns the Android VPN slot.\nRaw PCAP: ${if (pcapEnabled) "recording" else "disabled"}"
            !error.isNullOrBlank() -> "STATUS: STOPPED\nLast error: $error\nRaw PCAP: ${if (pcapReady) "ready to export" else "not available"}"
            else -> "STATUS: STOPPED\nRaw PCAP: ${if (pcapReady) "ready to export" else "not available"}"
        }
        pcapCheckBox.isChecked = pcapEnabled
        pcapCheckBox.isEnabled = !running
        exportPcapButton.isEnabled = !running && pcapReady
        updateSelectionText()
    }

    private fun updateSelectionText() {
        selectionText.text = if (selectedPackages.isEmpty()) {
            "Application filter: all apps except KNI"
        } else {
            "Application filter: ${selectedPackages.size} selected app(s)"
        }
    }

    private fun persistSelection() {
        getSharedPreferences(VpnCaptureService.PREFS, MODE_PRIVATE).edit()
            .putStringSet(KEY_SELECTED_APPS, selectedPackages.toSet())
            .apply()
    }

    @Suppress("DEPRECATION")
    private fun loadLaunchableApps(): List<LaunchableApp> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcher, 0)
            .mapNotNull { info ->
                val selectedPackage = info.activityInfo?.packageName ?: return@mapNotNull null
                if (selectedPackage == this@VpnCaptureActivity.packageName) return@mapNotNull null
                LaunchableApp(
                    label = info.loadLabel(packageManager).toString(),
                    packageName = selectedPackage,
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    private fun exportLastPcap() {
        val path = getSharedPreferences(VpnCaptureService.PREFS, MODE_PRIVATE)
            .getString(VpnCaptureService.KEY_PCAP_PATH, null)
            ?: return toast("No PCAP file is available")
        val source = File(path)
        if (!source.isFile || source.length() <= 24L) {
            return toast("The last PCAP file is missing or empty")
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/vnd.tcpdump.pcap"
            putExtra(Intent.EXTRA_TITLE, "KNI-${System.currentTimeMillis()}.pcap")
        }
        try {
            startActivityForResult(intent, REQUEST_PCAP_EXPORT)
        } catch (error: Exception) {
            toast(error.message ?: "Could not open the Android file picker")
        }
    }

    private fun copyPcapToUri(uri: Uri) {
        val path = getSharedPreferences(VpnCaptureService.PREFS, MODE_PRIVATE)
            .getString(VpnCaptureService.KEY_PCAP_PATH, null)
            ?: return toast("No PCAP file is available")
        val source = File(path)
        if (!source.isFile) return toast("The source PCAP file no longer exists")
        try {
            val output = contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("Android did not provide an output stream")
            FileInputStream(source).use { input ->
                output.use { destination -> input.copyTo(destination) }
            }
            toast("PCAP exported · ${source.length()} bytes")
        } catch (error: Exception) {
            toast(error.message ?: "PCAP export failed")
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_VPN_PERMISSION -> {
                if (resultCode == RESULT_OK) startVpnService()
                else toast("VPN authorization was not granted")
            }
            REQUEST_PCAP_EXPORT -> {
                val uri = data?.data
                if (resultCode == RESULT_OK && uri != null) copyPcapToUri(uri)
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            toast("Notifications are disabled; foreground capture may be harder to monitor")
        }
    }

    private fun text(value: String, size: Float, bold: Boolean) = TextView(this).apply {
        text = KniText.tr(this@VpnCaptureActivity, value)
        textSize = size
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(4), dp(8), dp(4), dp(8))
    }

    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = KniText.tr(this@VpnCaptureActivity, value)
        isAllCaps = false
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(6) }
    }

    private fun spacer(height: Int) = TextView(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) = Toast.makeText(this, KniText.tr(this, message), Toast.LENGTH_LONG).show()

    companion object {
        private const val REQUEST_VPN_PERMISSION = 4_100
        private const val REQUEST_NOTIFICATIONS = 4_101
        private const val REQUEST_PCAP_EXPORT = 4_102
        private const val KEY_SELECTED_APPS = "vpn_selected_app_packages"
    }
}
