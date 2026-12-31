package com.freevpn.vpn

import com.freevpn.data.model.ConnectionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards on the connection state machine.
 *
 * Connect may only start from DISCONNECTED or ERROR; disconnect may only
 * start from CONNECTING, CONNECTED or ERROR. Every other transition request
 * must be refused so duplicate taps never disturb a running tunnel.
 */
class VpnStatusRegistryTest {

    @Test
    fun `connect is allowed from the disconnected state`() {
        val registry = VpnStatusRegistry()
        assertTrue(registry.tryBeginConnecting())
        assertEquals(ConnectionStatus.CONNECTING, registry.current())
    }

    @Test
    fun `connect is allowed from the error state`() {
        val registry = VpnStatusRegistry()
        registry.publish(ConnectionStatus.ERROR)
        assertTrue(registry.tryBeginConnecting())
        assertEquals(ConnectionStatus.CONNECTING, registry.current())
    }

    @Test
    fun `a second connect is refused while a tunnel is running`() {
        val registry = VpnStatusRegistry()
        assertTrue(registry.tryBeginConnecting())
        registry.publish(ConnectionStatus.CONNECTED)
        assertFalse(registry.tryBeginConnecting())
        assertEquals(ConnectionStatus.CONNECTED, registry.current())
    }

    @Test
    fun `a second connect is refused while connecting`() {
        val registry = VpnStatusRegistry()
        assertTrue(registry.tryBeginConnecting())
        assertFalse(registry.tryBeginConnecting())
        assertEquals(ConnectionStatus.CONNECTING, registry.current())
    }

    @Test
    fun `disconnect is allowed while connected`() {
        val registry = VpnStatusRegistry()
        registry.publish(ConnectionStatus.CONNECTED)
        assertTrue(registry.tryBeginDisconnecting())
        assertEquals(ConnectionStatus.DISCONNECTING, registry.current())
    }

    @Test
    fun `disconnect is allowed while connecting`() {
        val registry = VpnStatusRegistry()
        assertTrue(registry.tryBeginConnecting())
        assertTrue(registry.tryBeginDisconnecting())
        assertEquals(ConnectionStatus.DISCONNECTING, registry.current())
    }

    @Test
    fun `disconnect is refused while already disconnected`() {
        val registry = VpnStatusRegistry()
        assertFalse(registry.tryBeginDisconnecting())
        assertEquals(ConnectionStatus.DISCONNECTED, registry.current())
    }

    @Test
    fun `disconnect is refused while already disconnecting`() {
        val registry = VpnStatusRegistry()
        registry.publish(ConnectionStatus.CONNECTED)
        assertTrue(registry.tryBeginDisconnecting())
        assertFalse(registry.tryBeginDisconnecting())
        assertEquals(ConnectionStatus.DISCONNECTING, registry.current())
    }
}