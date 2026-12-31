package com.freevpn.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cleanup contract of the test tunnel without Android APIs: close is safe when
 * nothing is open, releases a descriptor exactly once, and never double-closes.
 * Real establish() behaviour is verified on a device (see the task checklist).
 */
class TestTunnelCleanupTest {

    private fun tunnel() = TestTunnel(TunnelConfiguration.testDefault())

    @Test
    fun `a tunnel that was never established reports not established`() {
        assertFalse(tunnel().isEstablished)
    }

    @Test
    fun `closing a tunnel that was never established is safe`() {
        val tunnel = tunnel()
        tunnel.close()
        assertFalse(tunnel.isEstablished)
    }

    @Test
    fun `closing twice releases the descriptor only once`() {
        var closedCount = 0
        val fake = object : AutoCloseable {
            override fun close() { closedCount += 1 }
        }
        val tunnel = tunnel()
        tunnel.setDescriptorForTesting(fake)
        assertTrue(tunnel.isEstablished)
        tunnel.close()
        tunnel.close()
        assertEquals(1, closedCount)
        assertFalse(tunnel.isEstablished)
    }

    @Test
    fun `a simulated descriptor makes the tunnel established`() {
        val tunnel = tunnel()
        tunnel.setDescriptorForTesting(object : AutoCloseable {
            override fun close() {}
        })
        assertTrue(tunnel.isEstablished)
    }
}