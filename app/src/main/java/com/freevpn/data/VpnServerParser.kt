package com.freevpn.data

import com.freevpn.data.model.VpnServer

/**
 * Parses the plain-text server list published by VPNGate.
 *
 * The payload is a CSV-style document:
 *  - line 1: `*vpn_servers`
 *  - line 2: a `#`-prefixed header naming the 15 columns
 *  - one row per published server, 15 comma separated columns
 *  - a final `*` line terminating the list
 *
 * Unit semantics were verified against the figures published on
 * vpngate.net instead of assumed:
 *  - Ping is milliseconds (raw `26` displays as "26 ms").
 *  - Speed raw value / 1_000_000 is Mbps (raw `1146273848` displays as
 *    "1,146.27 Mbps").
 *  - Uptime raw value is milliseconds (raw `5644786153` displays as ~65 days).
 *
 * The payload publishes no protocol column and no maximum-session count, so
 * neither is invented: [VpnServer.protocol] is only populated when an OpenVPN
 * configuration is actually published, and sessions carry the published
 * concurrent-session figure. Being listed is not evidence that a server is
 * reachable, so nothing here claims verified availability.
 */
object VpnServerParser {

    /** Columns are positional; indices are pinned to the published header. */
    private const val COL_HOST = 0
    private const val COL_IP = 1
    private const val COL_PING = 3
    private const val COL_SPEED = 4
    private const val COL_COUNTRY_LONG = 5
    private const val COL_COUNTRY_SHORT = 6
    private const val COL_SESSIONS = 7
    private const val COL_UPTIME = 8
    private const val COL_CONFIG = 14

    /** Columns needed before a row can describe a server at all. */
    private const val MIN_COLUMNS = 8

    /** Raw speed value is one million bits per second below the Mbps figure. */
    private const val SPEED_DIVISOR = 1_000_000.0

    private const val UNKNOWN_COUNTRY = "Unknown"
    private const val OPENVPN_PROTOCOL = "OpenVPN"
    private const val MAX_HOST_LENGTH = 253

    private val IPV4_PATTERN = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val HOST_PATTERN =
        Regex("""^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)*$""")
    private val BASE64_PATTERN = Regex("""^[A-Za-z0-9+/=]+$""")

    /**
     * Parses the published payload into usable servers.
     *
     * Control lines (`*` / `#`), blank lines, rows with too few columns and
     * rows without a valid address are dropped. Rows are de-duplicated by
     * address so a repeated entry cannot be selected twice.
     */
    fun parse(raw: String): List<VpnServer> {
        if (raw.isBlank()) return emptyList()

        val byId = LinkedHashMap<String, VpnServer>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("*") || trimmed.startsWith("#")) continue
            val server = parseRow(trimmed) ?: continue
            byId.putIfAbsent(server.id, server)
        }
        return byId.values.toList()
    }

    private fun parseRow(line: String): VpnServer? {
        val fields = line.split(',')
        if (fields.size < MIN_COLUMNS) return null

        val host = fields[COL_HOST].trim()
        val ip = fields[COL_IP].trim()

        // A record without a usable address cannot be used or displayed.
        if (!isIpAddress(ip)) return null
        if (host.isNotEmpty() && !isHostName(host)) return null

        val countryCode = fields[COL_COUNTRY_SHORT].trim().uppercase()
            .takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
        val countryLong = fields[COL_COUNTRY_LONG].trim()

        val config = publishedConfig(fields)

        return VpnServer(
            id = ip,
            displayName = host.ifEmpty { ip },
            country = when {
                countryLong.isNotEmpty() -> countryLong
                countryCode != null -> countryCode
                else -> UNKNOWN_COUNTRY
            },
            countryCode = countryCode,
            ipAddress = ip,
            pingMillis = nonNegativeInt(fields.getOrNull(COL_PING)),
            speedMbps = nonNegativeLong(fields.getOrNull(COL_SPEED))?.let { it / SPEED_DIVISOR },
            vpnSessions = nonNegativeInt(fields.getOrNull(COL_SESSIONS)),
            uptimeMillis = nonNegativeLong(fields.getOrNull(COL_UPTIME)),
            protocol = if (config != null) OPENVPN_PROTOCOL else null,
            openvpnConfigBase64 = config,
        )
    }

    /**
     * The configuration column is the last column. Taking the final field
     * (rather than a fixed index) keeps it correct even when an earlier
     * free-text column happens to contain a comma.
     */
    private fun publishedConfig(fields: List<String>): String? {
        if (fields.size <= COL_CONFIG) return null
        val candidate = fields.last().trim()
        if (candidate.length < 10 || !BASE64_PATTERN.matches(candidate)) return null
        return candidate
    }

    private fun nonNegativeInt(value: String?): Int? =
        value?.trim()?.toIntOrNull()?.takeIf { it >= 0 }

    private fun nonNegativeLong(value: String?): Long? =
        value?.trim()?.toLongOrNull()?.takeIf { it >= 0 }

    private fun isIpAddress(value: String): Boolean {
        if (value.isEmpty()) return false
        if (value.contains(':')) return isIpv6(value)
        val match = IPV4_PATTERN.matchEntire(value) ?: return false
        return match.groupValues.drop(1).all { part ->
            part.length <= 3 && part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }

    private fun isIpv6(value: String): Boolean {
        if (!value.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' || c == ':' }) return false
        val groups = value.split(':').filter { it.isNotEmpty() }
        if (groups.isEmpty() || groups.size > 8) return false
        return groups.all { it.length <= 4 }
    }

    private fun isHostName(value: String): Boolean =
        value.length <= MAX_HOST_LENGTH && HOST_PATTERN.matches(value)
}