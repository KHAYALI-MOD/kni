package com.khayali.kni.ui

import android.app.Activity
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

object KniNavigation {
    private const val GOLD = 0xFFD4AF37.toInt()
    private const val MUTED = 0xFF9A9A9A.toInt()

    fun create(activity: Activity, active: String): LinearLayout {
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF181818.toInt())
            layoutDirection = View.LAYOUT_DIRECTION_LOCALE
            setPadding(4, 8, 4, 8)
        }
        val entries = listOf(
            Entry("Requests", "requests", MainActivity::class.java),
            Entry("Toolbox", "toolbox", ToolboxActivity::class.java),
            Entry("Config", "config", ConfigActivity::class.java),
            Entry("Settings", "settings", SettingsActivity::class.java),
        )
        entries.forEach { entry ->
            val selected = entry.key == active
            val item = TextView(activity).apply {
                text = if (selected) "●  " + KniText.tr(activity, entry.label) else KniText.tr(activity, entry.label)
                textSize = 12f
                gravity = Gravity.CENTER
                textDirection = View.TEXT_DIRECTION_LOCALE
                setTextColor(if (selected) GOLD else MUTED)
                setPadding(4, 10, 4, 10)
                setOnClickListener {
                    if (!selected) {
                        val intent = Intent(activity, entry.target).apply {
                            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        activity.startActivity(intent)
                        activity.finish()
                    }
                }
            }
            bar.addView(
                item,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        return bar
    }

    private data class Entry(
        val label: String,
        val key: String,
        val target: Class<out Activity>,
    )
}
