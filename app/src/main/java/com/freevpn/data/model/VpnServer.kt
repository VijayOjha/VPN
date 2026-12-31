package com.freevpn.data.model

/**
 * A VPN server offered by a free public server list.
 *
 * Every field describing a server comes straight from the published list.
 * VPNGate does not publish connection ports, a maximum-session count or an
 * explicit protocol column, so those are never invented here:
 *
 *  - [vpnSessions] is the number of *concurrent* sessions the source reports.
 *  - [protocol] is only set when the source publishes an OpenVPN config,
 *    because that is the single protocol the list actually evidences.
 *  - Presence in the list is NOT proof the server is reachable; nothing in
 *    this model claims independently verified availability.
 *
 * Connection details (port, negotiated cipher, tunnel state) will be added
 * when VPN connectivity is implemented in a later task.
 */
data class VpnServer(
    /** Stable identifier used to recognise a server across refreshes. */
    val id: String,
    /** Human-readable label: published hostname, falling back to the IP. */
    val displayName: String,
    /** Published country name, or the country code when no name is given. */
    val country: String,
    /** Published ISO-style country short code, null when absent or malformed. */
    val countryCode: String? = null,
    /** Published public IP address, null when absent or not a valid address. */
    val ipAddress: String? = null,
    /** Published round-trip latency in milliseconds, null when unpublished. */
    val pingMillis: Int? = null,
    /** Published line quality in Mbps, null when unpublished. */
    val speedMbps: Double? = null,
    /** Published concurrent VPN sessions, null when unpublished. */
    val vpnSessions: Int? = null,
    /** Published uptime in milliseconds, null when unpublished. */
    val uptimeMillis: Long? = null,
    /** Protocol evidenced by a published config, null when nothing is published. */
    val protocol: String? = null,
    /** Published OpenVPN configuration (base64), null when not published. */
    val openvpnConfigBase64: String? = null,
)