package com.freevpn.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Guards the retry bookkeeping the UI reads.
 *
 * The registry starts empty, publishes exactly what the service reports, and
 * resets so an earlier command never colours a later one.
 */
class ConnectionAttemptRegistryTest {

    @Test
    fun `bookkeeping starts empty`() {
        val registry = ConnectionAttemptRegistry()
        val info = registry.info.value

        assertEquals(0, info.attempts)
        assertNull(info.lastFailureReason)
    }

    @Test
    fun `publishing records attempts and the failure reason`() {
        val registry = ConnectionAttemptRegistry()
        registry.publish(2, "CONNECTION_FAILED")

        assertEquals(2, registry.info.value.attempts)
        assertEquals("CONNECTION_FAILED", registry.info.value.lastFailureReason)
    }

    @Test
    fun `publishing an empty reason clears the previous failure`() {
        val registry = ConnectionAttemptRegistry()
        registry.publish(1, "AUTH_FAILED")
        registry.publish(1, null)

        assertNull(registry.info.value.lastFailureReason)
        assertEquals(1, registry.info.value.attempts)
    }

    @Test
    fun `reset clears bookkeeping`() {
        val registry = ConnectionAttemptRegistry()
        registry.publish(3, "CONNECTION_FAILED")
        registry.reset()

        assertEquals(0, registry.info.value.attempts)
        assertNull(registry.info.value.lastFailureReason)
    }

    @Test
    fun `the process-wide registry is a single shared instance`() {
        assertSame(ConnectionAttempts.registry, ConnectionAttempts.registry)
    }
}