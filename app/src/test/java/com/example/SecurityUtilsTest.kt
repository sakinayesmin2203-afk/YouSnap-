package com.example

import com.example.ui.utils.SecurityUtils
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityUtilsTest {

    @Test
    fun hashAndVerifySixDigitPin_succeedsForCorrectPinAndFailsForOthers() {
        val hash = SecurityUtils.hashPin("123456")
        assertTrue(SecurityUtils.isHashedPin(hash))
        assertTrue(SecurityUtils.verifyPin("123456", hash))
        assertFalse(SecurityUtils.verifyPin("654321", hash))
        assertFalse(SecurityUtils.verifyPin("12345", hash))
        assertFalse(SecurityUtils.verifyPin("", hash))
    }

    @Test
    fun hashPin_usesUniqueSaltPerInvocation() {
        val hashA = SecurityUtils.hashPin("482910")
        val hashB = SecurityUtils.hashPin("482910")
        assertNotEquals(hashA, hashB)
        assertTrue(SecurityUtils.verifyPin("482910", hashA))
        assertTrue(SecurityUtils.verifyPin("482910", hashB))
    }

    @Test
    fun verifyPin_rejectsBlankStoredHash() {
        assertFalse(SecurityUtils.verifyPin("123456", ""))
        assertFalse(SecurityUtils.verifyPin("123456", "   "))
    }
}
