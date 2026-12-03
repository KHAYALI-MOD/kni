package com.khayali.kni.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.io.StringWriter
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.regex.Pattern
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.xml.sax.InputSource

class UtilityToolsActivity : KniActivity() {
    private lateinit var mode: String
    private lateinit var operation: Spinner
    private lateinit var inputA: EditText
    private lateinit var inputB: EditText
    private lateinit var passwordInput: EditText
    private lateinit var output: EditText
    private lateinit var inputBLabel: TextView
    private lateinit var passwordLabel: TextView
    private lateinit var resultImage: ImageView
    private var lastResult = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getStringExtra(EXTRA_MODE) ?: "view"
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        if (mode == "script") buildScriptRunner() else buildUtilityUi()
    }

    private fun buildUtilityUi() {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(DARK) }
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(24))
        }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "toolbox"))
        setContentView(page)

        root.addView(text(titleForMode(), 22f, GOLD, true))
        root.addView(text("Local processing · inputs remain on this device", 12f, MUTED))
        operation = Spinner(this)
        operation.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, operationsForMode())
        root.addView(operation)
        root.addView(spacer(10))
        root.addView(text("INPUT", 11f, GOLD, true))
        inputA = multiLine("Enter text or data")
        root.addView(inputA)
        inputBLabel = text("SECOND INPUT", 11f, GOLD, true)
        inputB = multiLine("Second text, payload or pattern")
        root.addView(inputBLabel)
        root.addView(inputB)
        passwordLabel = text("PASSPHRASE", 11f, GOLD, true)
        passwordInput = edit("AES passphrase (8+ characters)")
        passwordInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        root.addView(passwordLabel)
        root.addView(passwordInput)
        root.addView(button("RUN TOOL") { executeTool() })
        root.addView(spacer(10))
        root.addView(text("RESULT", 11f, GOLD, true))
        output = multiLine("Result")
        root.addView(output)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(button("COPY") { copyResult() }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(button("SAVE") { saveResult() }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(actions)
        resultImage = ImageView(this).apply {
            adjustViewBounds = true
            setBackgroundColor(Color.WHITE)
            visibility = View.GONE
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        root.addView(resultImage)
        operation.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateFieldVisibility()
            }
        }
        updateFieldVisibility()
    }

    private fun titleForMode(): String = when (mode) {
        "view" -> "JSON / XML VIEWER"
        "diff" -> "TEXT DIFF"
        "text" -> "TEXT EDITOR"
        "encode" -> "ENCODE / DECODE"
        "md5" -> "MD5 HASH"
        "aes" -> "AES-GCM CIPHER"
        "timestamp" -> "TIMESTAMP"
        "certificate" -> "CERTIFICATE TOOLS"
        "regexp" -> "REGULAR EXPRESSIONS"
        "qrcode" -> "QR CODE GENERATOR"
        else -> "UTILITY"
    }

    private fun operationsForMode(): List<String> = when (mode) {
        "view" -> listOf("JSON Format", "XML Format")
        "diff" -> listOf("Line Diff")
        "text" -> listOf("Text Editor")
        "encode" -> listOf("URL Encode", "URL Decode", "Base64 Encode", "Base64 Decode", "Unicode Encode", "Unicode Decode", "MD5")
        "md5" -> listOf("MD5")
        "aes" -> listOf("AES-GCM Encrypt", "AES-GCM Decrypt")
        "timestamp" -> listOf("Unix Timestamp")
        "certificate" -> listOf("Certificate Extract", "CA Subject Hash")
        "regexp" -> listOf("Regular Expression")
        "qrcode" -> listOf("QR Code")
        else -> listOf("Text Editor")
    }

    private fun updateFieldVisibility() {
        val selected = operationsForMode().getOrElse(operation.selectedItemPosition) { "" }
        val secondVisible = selected.contains("Diff", true) || selected.contains("Regular", true)
        inputBLabel.visibility = if (secondVisible) View.VISIBLE else View.GONE
        inputB.visibility = if (secondVisible) View.VISIBLE else View.GONE
        val passwordVisible = selected.contains("AES", true)
        passwordLabel.visibility = if (passwordVisible) View.VISIBLE else View.GONE
        passwordInput.visibility = if (passwordVisible) View.VISIBLE else View.GONE
        resultImage.visibility = View.GONE
    }

    private fun executeTool() {
        val selected = operation.selectedItem?.toString().orEmpty()
        val first = inputA.text.toString()
        val second = inputB.text.toString()
        val password = passwordInput.text.toString()
        runCatching {
            when (selected) {
                "JSON Format" -> formatJson(first)
                "XML Format" -> formatXml(first)
                "Line Diff" -> lineDiff(first, second)
                "Text Editor" -> first
                "URL Encode" -> URLEncoder.encode(first, "UTF-8")
                "URL Decode" -> URLDecoder.decode(first, "UTF-8")
                "Base64 Encode" -> android.util.Base64.encodeToString(first.toByteArray(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP)
                "Base64 Decode" -> String(android.util.Base64.decode(first.trim(), android.util.Base64.DEFAULT), StandardCharsets.UTF_8)
                "Unicode Encode" -> encodeUnicode(first)
                "Unicode Decode" -> decodeUnicode(first)
                "MD5" -> digest("MD5", first)
                "AES-GCM Encrypt" -> encryptAes(first, password)
                "AES-GCM Decrypt" -> decryptAes(first, password)
                "Unix Timestamp" -> timestamp(first)
                "Certificate Extract" -> inspectCertificate(first, false)
                "CA Subject Hash" -> inspectCertificate(first, true)
                "Regular Expression" -> regexMatches(first, second)
                "QR Code" -> {
                    generateQr(first)
                    "QR generated from " + first.length + " characters."
                }
                else -> first
            }
        }.onSuccess {
            lastResult = it
            output.setText(it)
            if (selected != "QR Code") resultImage.visibility = View.GONE
        }.onFailure {
            lastResult = ""
            output.setText("ERROR: " + (it.message ?: it.javaClass.simpleName))
        }
    }

    private fun formatJson(value: String): String {
        require(value.isNotBlank()) { "Enter JSON text" }
        return when (val parsed = JSONTokener(value).nextValue()) {
            is JSONObject -> parsed.toString(2)
            is JSONArray -> parsed.toString(2)
            else -> throw IllegalArgumentException("Input must be a JSON object or array")
        }
    }

    private fun formatXml(value: String): String {
        require(value.isNotBlank()) { "Enter XML text" }
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            setXIncludeAware(false)
            isExpandEntityReferences = false
        }
        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(value)))
        val transformerFactory = TransformerFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "")
            setAttribute("http://javax.xml.XMLConstants/property/accessExternalStylesheet", "")
        }
        val transformer = transformerFactory.newTransformer().apply {
            setOutputProperty(OutputKeys.INDENT, "yes")
            setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no")
            setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2")
        }
        val writer = StringWriter()
        transformer.transform(DOMSource(document), StreamResult(writer))
        return writer.toString()
    }

    private fun lineDiff(left: String, right: String): String {
        val a = left.lines()
        val b = right.lines()
        require(a.size.toLong() * b.size.toLong() <= 1_000_000L) {
            "Diff is limited to one million line-pairs"
        }
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.size - 1 downTo 0) for (j in b.size - 1 downTo 0) {
            dp[i][j] = if (a[i] == b[j]) 1 + dp[i + 1][j + 1]
            else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val out = StringBuilder()
        var i = 0
        var j = 0
        while (i < a.size || j < b.size) {
            when {
                i < a.size && j < b.size && a[i] == b[j] -> { out.append("  ").append(a[i]).append('\n'); i++; j++ }
                j < b.size && (i == a.size || dp[i][j + 1] >= dp[i + 1][j]) -> { out.append("+ ").append(b[j]).append('\n'); j++ }
                else -> { out.append("- ").append(a[i]).append('\n'); i++ }
            }
        }
        return out.toString()
    }

    private fun encodeUnicode(value: String): String = buildString {
        value.forEach { ch -> append("\\u").append(ch.code.toString(16).uppercase(Locale.ROOT).padStart(4, '0')) }
    }

    private fun decodeUnicode(value: String): String =
        Regex("""\\u([0-9a-fA-F]{4})""").replace(value) { match ->
            match.groupValues[1].toInt(16).toChar().toString()
        }

    private fun digest(algorithm: String, value: String): String =
        MessageDigest.getInstance(algorithm).digest(value.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun encryptAes(plain: String, passphrase: String): String {
        require(passphrase.length >= 8) { "AES passphrase must contain at least 8 characters" }
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, nonce))
        val encrypted = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val magic = AES_MAGIC.toByteArray(StandardCharsets.US_ASCII)
        return android.util.Base64.encodeToString(magic + salt + nonce + encrypted, android.util.Base64.NO_WRAP)
    }

    private fun decryptAes(encoded: String, passphrase: String): String {
        require(passphrase.length >= 8) { "AES passphrase must contain at least 8 characters" }
        val packed = android.util.Base64.decode(encoded.trim(), android.util.Base64.DEFAULT)
        val magic = AES_MAGIC.toByteArray(StandardCharsets.US_ASCII)
        require(packed.size > magic.size + 16 + 12 + 16) { "Ciphertext is too short" }
        require(packed.copyOfRange(0, magic.size).contentEquals(magic)) { "Unknown KNI AES format" }
        val salt = packed.copyOfRange(magic.size, magic.size + 16)
        val nonce = packed.copyOfRange(magic.size + 16, magic.size + 28)
        val cipherText = packed.copyOfRange(magic.size + 28, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, nonce))
        return String(cipher.doFinal(cipherText), StandardCharsets.UTF_8)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 120_000, 256)
        return try {
            SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun timestamp(value: String): String {
        val millis = if (value.isBlank()) System.currentTimeMillis() else {
            val number = value.trim().toLongOrNull() ?: throw IllegalArgumentException("Enter Unix seconds or milliseconds")
            if (kotlin.math.abs(number) < 100_000_000_000L) number * 1000L else number
        }
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).apply { timeZone = TimeZone.getDefault() }
        return "Unix seconds: " + millis / 1000L + "\nUnix milliseconds: " + millis + "\nLocal time: " + format.format(Date(millis))
    }

    private fun inspectCertificate(input: String, subjectHashOnly: Boolean): String {
        require(input.isNotBlank()) { "Paste a PEM or Base64/DER X.509 certificate" }
        val bytes = if (input.contains("-----BEGIN CERTIFICATE-----")) {
            val body = input.replace("-----BEGIN CERTIFICATE-----", "")
                .replace("-----END CERTIFICATE-----", "").filterNot { it.isWhitespace() }
            android.util.Base64.decode(body, android.util.Base64.DEFAULT)
        } else {
            val compact = input.filterNot { it.isWhitespace() }
            runCatching { android.util.Base64.decode(compact, android.util.Base64.DEFAULT) }
                .getOrElse { input.toByteArray(StandardCharsets.ISO_8859_1) }
        }
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
        val sha1 = MessageDigest.getInstance("SHA-1").digest(cert.subjectX500Principal.encoded)
        val hash = (sha1[3].toLong() and 255L shl 24) or
            ((sha1[2].toLong() and 255L) shl 16) or
            ((sha1[1].toLong() and 255L) shl 8) or (sha1[0].toLong() and 255L)
        val subjectHash = java.lang.Long.toHexString(hash).padStart(8, '0')
        if (subjectHashOnly) return subjectHash
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            .joinToString(":") { "%02X".format(it) }
        val pem = android.util.Base64.encodeToString(cert.encoded, android.util.Base64.NO_WRAP)
            .chunked(64).joinToString("\n")
        return "Subject: " + cert.subjectX500Principal.name +
            "\nIssuer: " + cert.issuerX500Principal.name +
            "\nSerial: " + cert.serialNumber.toString(16) +
            "\nValid from: " + cert.notBefore +
            "\nValid until: " + cert.notAfter +
            "\nSignature: " + cert.sigAlgName +
            "\nCA: " + (cert.basicConstraints >= 0) +
            "\nOpenSSL-style subject hash: " + subjectHash +
            "\nSHA-256 fingerprint: " + fingerprint +
            "\n\n-----BEGIN CERTIFICATE-----\n" + pem + "\n-----END CERTIFICATE-----"
    }

    private fun regexMatches(patternText: String, target: String): String {
        require(patternText.isNotEmpty()) { "Enter a regular expression in the first input" }
        val matcher = Pattern.compile(patternText).matcher(target)
        val result = StringBuilder()
        var count = 0
        while (matcher.find() && count < 500) {
            count++
            result.append("#").append(count).append(" [").append(matcher.start()).append("..").append(matcher.end())
                .append("] ").append(matcher.group()).append('\n')
            for (group in 1..matcher.groupCount()) {
                result.append("  group ").append(group).append(": ").append(matcher.group(group)).append('\n')
            }
        }
        if (count == 0) return "No matches"
        if (count == 500) result.append("[stopped after 500 matches]")
        return result.toString()
    }

    private fun generateQr(value: String) {
        require(value.isNotBlank()) { "Enter text or URL for the QR code" }
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 512, 512)
        val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            bitmap.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
        }
        resultImage.setImageBitmap(bitmap)
        resultImage.visibility = View.VISIBLE
    }

    private fun buildScriptRunner() {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(DARK) }
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(20)) }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "toolbox"))
        setContentView(page)
        root.addView(text("JAVASCRIPT RUNNER", 22f, GOLD, true))
        root.addView(text("Local WebView execution · file access and network loads disabled", 12f, MUTED))
        val source = multiLine("Enter JavaScript statements or an expression")
        val result = multiLine("Script result")
        root.addView(source)
        root.addView(result)
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.blockNetworkLoads = true
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
            addJavascriptInterface(object {
                @JavascriptInterface fun publish(value: String) {
                    runOnUiThread { result.setText(value) }
                }
            }, "KniResult")
            loadDataWithBaseURL("https://kni.local/", "<html><meta charset='utf-8'></html>", "text/html", "UTF-8", null)
            visibility = View.GONE
        }
        root.addView(web, LinearLayout.LayoutParams(1, 1))
        root.addView(button("RUN SCRIPT") {
            val quoted = JSONObject.quote(source.text.toString())
            val js = "(function(){try{var v=(new Function(" + quoted + "))();KniResult.publish(String(v));}catch(e){KniResult.publish('ERROR: '+e);}})();"
            web.evaluateJavascript(js, null)
        })
    }

    private fun copyResult() {
        if (lastResult.isBlank()) return
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("KNI Toolbox", lastResult))
    }

    private fun saveResult() {
        if (lastResult.isBlank()) return
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, "kni-tool-result.txt")
        }
        startActivityForResult(intent, REQUEST_SAVE)
    }

    @Deprecated("Uses Android document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SAVE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            contentResolver.openOutputStream(uri)?.use { it.write(lastResult.toByteArray(StandardCharsets.UTF_8)) }
                ?: throw java.io.IOException("Cannot open destination")
        }.onFailure { output.setText("SAVE ERROR: " + it.message) }
    }

    private fun edit(hint: String) = EditText(this).apply {
        this.hint = KniText.tr(this@UtilityToolsActivity, hint); setTextColor(WHITE); setHintTextColor(MUTED); textSize = 14f; setSingleLine(true)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(CARD); cornerRadius = dp(8).toFloat(); setStroke(dp(1), EDGE)
        }
    }

    private fun multiLine(hint: String) = EditText(this).apply {
        this.hint = KniText.tr(this@UtilityToolsActivity, hint); setTextColor(WHITE); setHintTextColor(MUTED); textSize = 13f
        minLines = 4; maxLines = 14
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(CARD); cornerRadius = dp(8).toFloat(); setStroke(dp(1), EDGE)
        }
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = KniText.tr(this@UtilityToolsActivity, label); isAllCaps = false; setTextColor(Color.BLACK); setBackgroundColor(GOLD)
        setOnClickListener { action() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply { text = KniText.tr(this@UtilityToolsActivity, value); textSize = size; setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private fun spacer(height: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(height)) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_MODE = "utility_mode"
        private const val REQUEST_SAVE = 7_501
        private const val AES_MAGIC = "KNI-AES1"
        private const val DARK = 0xFF101010.toInt()
        private const val CARD = 0xFF1B1B1B.toInt()
        private const val EDGE = 0xFF353535.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
    }
}
