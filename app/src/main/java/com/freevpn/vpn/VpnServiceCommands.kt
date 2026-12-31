package com.freevpn.vpn

/** The commands the VPN service understands. Kept free of Android classes so
 *  command mapping is unit-testable. */
enum class VpnCommand {
    /** Start an OpenVPN 3 session for the selected server. */
    CONNECT,

    /** Stop the running OpenVPN 3 session. */
    DISCONNECT,

    /** Unknown or missing action: the start is abandoned and cleaned up. */
    NONE,
}

/**
 * Intent contract between the UI and [FreeVpnService].
 *
 * Commands are explicit and idempotent: a duplicate CONNECT while the tunnel is
 * up is ignored by the service, and a duplicate DISCONNECT is a no-op.
 */
object VpnServiceCommands {
    const val ACTION_CONNECT = "com.freevpn.vpn.action.CONNECT"
    const val ACTION_DISCONNECT = "com.freevpn.vpn.action.DISCONNECT"

    /** Optional: the selected server's country, shown in the status notification. */
    const val EXTRA_SERVER_COUNTRY = "com.freevpn.vpn.extra.SERVER_COUNTRY"

    /**
     * Required for CONNECT: the selected server's published OpenVPN profile,
     * Base64 encoded. It is decoded in memory and handed to the native core
     * verbatim; a missing or undecodable value makes the start fail before the
     * engine is touched.
     */
    const val EXTRA_SERVER_CONFIG_BASE64 = "com.freevpn.vpn.extra.SERVER_CONFIG_BASE64"

    /**
     * Stable identity of the selected server, for connection history bookkeeping.
     *
     * Never handed to the engine: failures are recorded against it so ranking can
     * defer that server, and a successful connection clears its records.
     */
    const val EXTRA_SERVER_ID = "com.freevpn.vpn.extra.SERVER_ID"

    /** Human-readable server name, used for diagnostics and history labels only. */
    const val EXTRA_SERVER_NAME = "com.freevpn.vpn.extra.SERVER_NAME"

    /** Maps an incoming intent action to a command; anything unrecognised is NONE. */
    fun commandFor(action: String?): VpnCommand = when (action) {
        ACTION_CONNECT -> VpnCommand.CONNECT
        ACTION_DISCONNECT -> VpnCommand.DISCONNECT
        else -> VpnCommand.NONE
    }
}