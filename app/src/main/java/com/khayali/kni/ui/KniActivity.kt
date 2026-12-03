package com.khayali.kni.ui

import android.app.Activity
import android.content.Context
import android.os.Bundle

/**
 * Shared activity base: applies the user's app language before inflating UI.
 * API 33+ is also integrated with Android's per-app language settings.
 */
open class KniActivity : Activity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(KniLocale.wrap(newBase))
    }
}
