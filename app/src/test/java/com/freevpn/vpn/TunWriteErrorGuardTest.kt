package com.freevpn.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Detection contract of the stuck-TUN-write guard.
 *
 * The guard must trip exactly once per session on a flood of consecutive
 * "TUN write exception" lines, never trip on isolated errors or unrelated log
 * output, and stay silent once it has reported a session.
 */
class TunWriteErrorGuardTest {

    private val floodLine = "TUN write exception: write_some: I/O error"

    private fun guard(threshold: Int = TunWriteErrorGuard.DEFAULT_THRESHOLD) =
        TunWriteErrorGuard(threshold)

    @Test
    fun `a fresh guard is not stuck`() {
        val guard = guard()
        assertFalse(guard.stuck)
        assertFalse(guard.accept("CONNECTED"))
    }

    @Test
    fun `isolated write errors never trip the guard`() {
        val guard = guard(3)
        assertFalse(guard.accept(floodLine))
        assertFalse(guard.accept("TUN address applied: 10.0.0.2/24"))
        assertFalse(guard.accept(floodLine))
        assertFalse(guard.stuck)
    }

    @Test
    fun `consecutive write errors trip the guard exactly at the threshold`() {
        val guard = guard(3)
        assertFalse(guard.accept(floodLine))
        assertFalse(guard.accept(floodLine))
        assertTrue(guard.accept(floodLine))
        assertTrue(guard.stuck)
    }

    @Test
    fun `the guard reports a session exactly once`() {
        val guard = guard(3)
        repeat(3) { guard.accept(floodLine) }
        assertTrue(guard.stuck)
        // Later flood lines are still counted but never reported again.
        repeat(10) { assertFalse(guard.accept(floodLine)) }
        assertTrue(guard.stuck)
    }

    @Test
    fun `unrelated log output resets the consecutive count`() {
        val guard = guard(3)
        repeat(2) { guard.accept(floodLine) }
        guard.accept("CONNECTION_INFO")
        assertFalse(guard.accept(floodLine))
        assertFalse(guard.stuck)
    }

    @Test
    fun `the marker is a substring of the native log line`() {
        val guard = guard(1)
        assertTrue(guard.accept("2026-01-01 TUN write exception: write_some: I/O error"))
    }

    @Test
    fun `the default threshold is the documented constant`() {
        assertEquals(25, TunWriteErrorGuard.DEFAULT_THRESHOLD)
    }
}