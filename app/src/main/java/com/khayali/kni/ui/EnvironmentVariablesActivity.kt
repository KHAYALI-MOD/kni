package com.khayali.kni.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class EnvironmentVariablesActivity : KniActivity() {
    private val preferences by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private lateinit var list: LinearLayout
    private lateinit var keyInput: EditText
    private lateinit var valueInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = DARK
        window.navigationBarColor = DARK
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(DARK) }
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(22))
        }
        scroll.addView(root)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(KniNavigation.create(this, "config"))
        setContentView(page)

        root.addView(text("ENVIRONMENT VARIABLES", 21f, GOLD, true))
        root.addView(text("Use {{NAME}} in HTTP Compose and Replay Tasks. Values stay in local app storage.", 12f, MUTED))
        keyInput = field("API_BASE", "Variable name")
        valueInput = field("https://api.example.com", "Variable value")
        root.addView(keyInput)
        root.addView(valueInput)
        root.addView(button("SAVE / UPDATE") { save() })
        root.addView(spacer(14))
        root.addView(text("SAVED VARIABLES", 12f, GOLD, true))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        refresh()
    }

    private fun save() {
        val key = keyInput.text.toString().trim()
        val value = valueInput.text.toString()
        if (!key.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,63}"))) {
            toast("Name must match [A-Za-z_][A-Za-z0-9_]* and be at most 64 characters")
            return
        }
        preferences.edit().putString(key, value).apply()
        keyInput.setText("")
        valueInput.setText("")
        refresh()
        toast("Variable saved locally")
    }

    private fun refresh() {
        if (!::list.isInitialized) return
        list.removeAllViews()
        val entries = preferences.all.entries
            .filter { it.value is String }
            .sortedBy { it.key.lowercase() }
        if (entries.isEmpty()) {
            list.addView(text("No environment variables yet.", 12f, MUTED))
            return
        }
        entries.forEach { entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(CARD); cornerRadius = dp(8).toFloat(); setStroke(dp(1), EDGE)
                }
            }
            row.addView(text("{{" + entry.key + "}}", 14f, WHITE, true))
            val value = entry.value as String
            row.addView(text(if (value.length > 240) value.take(240) + "…" else value, 11f, MUTED))
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(button("EDIT") {
                keyInput.setText(entry.key)
                valueInput.setText(value)
                keyInput.requestFocus()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(button("DELETE") {
                preferences.edit().remove(entry.key).apply()
                refresh()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(actions)
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
    }

    private fun field(hint: String, description: String) = EditText(this).apply {
        this.hint = description + " · " + hint
        setTextColor(WHITE); setHintTextColor(MUTED); textSize = 13f
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(CARD); cornerRadius = dp(8).toFloat(); setStroke(dp(1), EDGE)
        }
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }
    }

    private fun button(label: String, click: () -> Unit) = android.widget.Button(this).apply {
        text = KniText.tr(this@EnvironmentVariablesActivity, label); isAllCaps = false; setTextColor(Color.BLACK); setBackgroundColor(GOLD)
        setOnClickListener { click() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply { text = KniText.tr(this@EnvironmentVariablesActivity, value); textSize = size; setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private fun spacer(height: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(height)) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()

    companion object {
        private const val PREFS = "kni_environment_variables"
        private const val DARK = 0xFF101010.toInt()
        private const val CARD = 0xFF1B1B1B.toInt()
        private const val EDGE = 0xFF353535.toInt()
        private const val WHITE = 0xFFF2F2F2.toInt()
        private const val MUTED = 0xFFAAAAAA.toInt()
        private const val GOLD = 0xFFD4AF37.toInt()
    }
}
