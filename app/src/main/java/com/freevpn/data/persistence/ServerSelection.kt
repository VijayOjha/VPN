package com.freevpn.data.persistence

/**
 * The server the user selected, persisted so it survives restarts.
 *
 * [ipAddress] is the stable identifier (the parser pins a server's id to its
 * published IP address); [hostName] is kept when the source publishes one so a
 * refresh can re-match even if the address changes. The published Base64
 * [openvpnConfigBase64] is stored alongside the identity so a restored
 * selection can still start a tunnel when the server is no longer in the
 * freshly fetched published list. The whole server list is never stored.
 */
data class ServerSelection(
    val ipAddress: String,
    val hostName: String?,
    val country: String?,
    val countryCode: String?,
    /** Published Base64 OpenVPN profile; null when the source published none. */
    val openvpnConfigBase64: String? = null,
)