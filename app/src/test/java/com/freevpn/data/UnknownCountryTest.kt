package com.freevpn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnknownCountryTest {

    @Test
    fun `null country is unknown`() {
        assertTrue(UnknownCountry.isUnknown(null))
    }

    @Test
    fun `blank and whitespace countries are unknown`() {
        assertTrue(UnknownCountry.isUnknown(""))
        assertTrue(UnknownCountry.isUnknown("   "))
    }

    @Test
    fun `the sentinel is unknown in any case variant`() {
        assertTrue(UnknownCountry.isUnknown("Unknown"))
        assertTrue(UnknownCountry.isUnknown("unknown"))
        assertTrue(UnknownCountry.isUnknown("UNKNOWN"))
        assertTrue(UnknownCountry.isUnknown("  Unknown  "))
    }

    @Test
    fun `a real published country is not unknown`() {
        assertFalse(UnknownCountry.isUnknown("Japan"))
        assertFalse(UnknownCountry.isUnknown("Turkey"))
        assertFalse(UnknownCountry.isUnknown("  Brazil  "))
    }

    @Test
    fun `the label matches the parser sentinel`() {
        assertEquals("Unknown", UnknownCountry.LABEL)
    }
}