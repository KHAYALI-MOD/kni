package com.khayali.kni.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkExitClassifierTest {
    @Test
    fun acceptsUsCountryCodeWithoutCaseSensitivity() {
        assertTrue(NetworkExitClassifier.isUnitedStates("US"))
        assertTrue(NetworkExitClassifier.isUnitedStates("us"))
        assertTrue(NetworkExitClassifier.isUnitedStates(" US "))
    }

    @Test
    fun rejectsOtherOrMissingCountryCodes() {
        assertFalse(NetworkExitClassifier.isUnitedStates("YE"))
        assertFalse(NetworkExitClassifier.isUnitedStates("USA"))
        assertFalse(NetworkExitClassifier.isUnitedStates(""))
        assertFalse(NetworkExitClassifier.isUnitedStates(null))
    }
}
