package com.khayali.kni.net

/** Classifies only the country code returned for a completed proxy-routed lookup. */
internal object NetworkExitClassifier {
    fun isUnitedStates(countryCode: String?): Boolean =
        countryCode?.trim()?.equals("US", ignoreCase = true) == true
}
