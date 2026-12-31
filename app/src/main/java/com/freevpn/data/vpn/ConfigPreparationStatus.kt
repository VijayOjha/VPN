package com.freevpn.data.vpn

/**
 * Result of preparing a published Base64 OpenVPN configuration.
 *
 * [Available]   - decoded successfully and recognisable as an OpenVPN
 *                 configuration that publishes a remote endpoint.
 * [Missing]     - the source published no configuration at all.
 * [Invalid]     - the published value could not be decoded, decoded to
 *                 empty text, or does not look like an OpenVPN
 *                 configuration.
 * [Unsupported] - recognisable as an OpenVPN configuration but without the
 *                 remote directive needed to prepare a connection, i.e. it
 *                 cannot be turned into usable connection material.
 */
sealed class ConfigPreparationStatus {
    data object Available : ConfigPreparationStatus()
    data object Missing : ConfigPreparationStatus()
    data class Invalid(val reason: String) : ConfigPreparationStatus()
    data class Unsupported(val reason: String) : ConfigPreparationStatus()
}

/**
 * Prepared configuration material.
 *
 * [configuration] keeps the decoded text so a future VPN engine can consume
 * it verbatim; nothing here is ever executed or logged, and the published
 * value is treated as untrusted input.
 */
data class PreparedOpenvpnConfig(
    val status: ConfigPreparationStatus,
    val configuration: String? = null,
    val remoteEndpoint: String? = null,
    val remotePort: Int? = null,
)