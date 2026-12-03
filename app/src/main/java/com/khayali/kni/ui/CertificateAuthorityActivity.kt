package com.khayali.kni.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.khayali.kni.KniApplication
import com.khayali.kni.tls.CaAuthorityInfo
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

class CertificateAuthorityActivity : KniActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private var currentInfo: CaAuthorityInfo? = null
    private var pendingExport = false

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
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "config"))
        setContentView(page)
        render(null, null)
        refreshInfo()
    }

    private fun refreshInfo() {
        worker.execute {
            val result = runCatching { manager().getInfo() }
            runOnUiThread {
                result.onSuccess { info ->
                    currentInfo = info
                    render(info, null)
                }.onFailure {
                    render(null, it.message ?: KniText.tr(this, "CA operation failed"))
                }
            }
        }
    }

    private fun render(info: CaAuthorityInfo?, error: String?) {
        root.removeAllViews()
        root.addView(text(KniText.tr(this, "LOCAL CERTIFICATE AUTHORITY"), 22f, GOLD, true))
        root.addView(text(KniText.tr(this, "Create and manage KNI's local root certificate"), 12f, MUTED))
        root.addView(spacer(10))
        root.addView(text(
            if (info == null) KniText.tr(this, "No local CA has been created yet.")
            else KniText.tr(this, "Manual installation is required"),
            13f,
            if (info == null) MUTED else GOLD,
            true,
        ))
        error?.let { root.addView(text(KniText.tr(this, "CA operation failed") + ": " + it, 12f, WARNING)) }

        root.addView(spacer(8))
        root.addView(button(KniText.tr(this, "CREATE / LOAD LOCAL CA")) { createOrLoad() })

        if (info != null) {
            root.addView(spacer(12))
            val rows = listOf(
                KniText.tr(this, "Subject") to info.subject,
                KniText.tr(this, "Serial number") to info.serialHex,
                KniText.tr(this, "Valid from") to DateFormat.getDateTimeInstance().format(Date(info.notBeforeMillis)),
                KniText.tr(this, "Valid until") to DateFormat.getDateTimeInstance().format(Date(info.notAfterMillis)),
                KniText.tr(this, "SHA-256 fingerprint") to info.sha256Fingerprint,
            )
            rows.forEach { (label, value) ->
                root.addView(text(label, 11f, GOLD, true))
                root.addView(text(value, 12f, WHITE).apply { setTextIsSelectable(true) })
                root.addView(spacer(5))
            }
            root.addView(button(KniText.tr(this, "EXPORT PUBLIC CA CERTIFICATE (.CER)")) { exportCertificate() })
            root.addView(button(KniText.tr(this, "COPY SHA-256 FINGERPRINT")) {
                copyFingerprint(info.sha256Fingerprint)
            })
            root.addView(button(KniText.tr(this, "REGENERATE ROOT CA")) { confirmRegenerate() })
        }

        root.addView(spacer(14))
        root.addView(text(
            KniText.tr(this, "The root private key is encrypted with AES-GCM. Its AES key is held by Android Keystore; the private key is never exported."),
            12f, MUTED,
        ))
        root.addView(spacer(10))
        root.addView(text(KniText.tr(this, "Export the .cer file, then open Settings > Security & privacy > More security settings > Encryption & credentials > Install a certificate > CA certificate. Menu wording can vary by device."), 12f, WHITE))
        root.addView(button(KniText.tr(this, "OPEN ANDROID SECURITY SETTINGS")) {
            runCatching { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
                .onFailure { toast(it.message ?: "Could not open Android Settings") }
        })
        root.addView(spacer(10))
        root.addView(text(
            KniText.tr(this, "Installing a user CA does not make every app trust it. Apps may need to opt into user certificates; certificate pinning, custom trust managers and native TLS can still reject interception."),
            12f, WARNING,
        ))
        root.addView(spacer(10))
        root.addView(text(
            KniText.tr(this, "CA management only: TLS interception and HTTPS decryption are not enabled in this build. CONNECT traffic remains an opaque TLS tunnel until a separately tested interception engine is added."),
            12f, MUTED,
        ))
    }

    private fun createOrLoad() {
        worker.execute {
            val result = runCatching { manager().getOrCreate() }
            runOnUiThread {
                result.onSuccess {
                    currentInfo = it
                    render(it, null)
                    toast(KniText.tr(this, "KNI root CA was created and verified."))
                }.onFailure {
                    render(currentInfo, it.message ?: KniText.tr(this, "CA operation failed"))
                    toast(it.message ?: KniText.tr(this, "CA operation failed"))
                }
            }
        }
    }

    private fun confirmRegenerate() {
        AlertDialog.Builder(this)
            .setTitle(KniText.tr(this, "REGENERATE ROOT CA"))
            .setMessage(KniText.tr(this, "Regenerating changes the root certificate. Devices that trusted the previous certificate must install the new one. Continue?"))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> regenerate() }
            .show()
    }

    private fun regenerate() {
        worker.execute {
            val result = runCatching {
                manager().delete()
                manager().create()
            }
            runOnUiThread {
                result.onSuccess {
                    currentInfo = it
                    render(it, null)
                    toast(KniText.tr(this, "A new KNI root CA was generated. Export and install the new public certificate."))
                }.onFailure {
                    render(currentInfo, it.message ?: KniText.tr(this, "CA operation failed"))
                }
            }
        }
    }

    private fun exportCertificate() {
        if (currentInfo == null) return toast(KniText.tr(this, "No local CA has been created yet."))
        pendingExport = true
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/x-x509-ca-cert"
            putExtra(Intent.EXTRA_TITLE, KniText.tr(this@CertificateAuthorityActivity, "KNI-Local-Root-CA.cer"))
        }
        startActivityForResult(intent, REQUEST_EXPORT_CERTIFICATE)
    }

    @Deprecated("Uses the platform document picker for API 26+ compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_EXPORT_CERTIFICATE || !pendingExport) return
        pendingExport = false
        val uri: Uri = data?.data ?: return
        worker.execute {
            val result = runCatching {
                val certificate = manager().exportCertificateDer()
                val output = contentResolver.openOutputStream(uri, "w")
                    ?: throw IllegalStateException("Could not open the selected certificate file")
                output.use {
                    it.write(certificate)
                    it.flush()
                }
            }
            runOnUiThread {
                result.onSuccess { toast(KniText.tr(this, "Public CA certificate exported.")) }
                    .onFailure { toast(it.message ?: KniText.tr(this, "CA operation failed")) }
            }
        }
    }

    private fun copyFingerprint(fingerprint: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("KNI CA SHA-256", fingerprint))
        toast(KniText.tr(this, "CA fingerprint copied."))
    }

    private fun manager() = (application as KniApplication).certificateAuthorityManager

    private fun button(label: String, action: () -> Unit) = android.widget.Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(DARK)
        setBackgroundColor(GOLD)
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(7) }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun spacer(height: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_EXPORT_CERTIFICATE = 8_701
        private const val DARK = 0xFF101010.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
        private const val WARNING = 0xFFFFB74D.toInt()
    }
}
