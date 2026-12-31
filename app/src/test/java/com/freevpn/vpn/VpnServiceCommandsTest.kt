package com.freevpn.vpn

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Command mapping for the service intents.
 *
 * The connect and disconnect actions map to their commands; a missing or
 * unknown action maps to NONE so the service can ignore it safely rather
 * than guessing what the caller intended.
 */
class VpnServiceCommandsTest {

    @Test
    fun `the connect action maps to the connect command`() {
        assertEquals(VpnCommand.CONNECT, VpnServiceCommands.commandFor(VpnServiceCommands.ACTION_CONNECT))
    }

    @Test
    fun `the disconnect action maps to the disconnect command`() {
        assertEquals(VpnCommand.DISCONNECT, VpnServiceCommands.commandFor(VpnServiceCommands.ACTION_DISCONNECT))
    }

    @Test
    fun `a missing action maps to none`() {
        assertEquals(VpnCommand.NONE, VpnServiceCommands.commandFor(null))
    }

    @Test
    fun `an unknown action maps to none`() {
        assertEquals(VpnCommand.NONE, VpnServiceCommands.commandFor("com.freevpn.action.UNKNOWN"))
    }
}