package com.freevpn.data.vpn

/**
 * Prepares a published Base64 OpenVPN configuration for a future VPN engine.
 *
 * Rules:
 * - The published value is treated as untrusted text: it is decoded and
 *   inspected, never executed, written to disk, or logged.
 * - Directives are never invented; only what the source published is used.
 * - The first published `remote` directive determines the endpoint and port
 *   when present (a later duplicate remote cannot override it).
 * - A recognised configuration without a remote directive is Unsupported:
 *   there is not enough published material to prepare a connection.
 *
 * The Base64 decoding is self-contained because `java.util.Base64` requires
 * API 26 (this app supports API 24) and `android.util.Base64` is unavailable
 * in plain JVM unit tests.
 */
object OpenvpnConfigPreparer {

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val PADDING = -1
    private const val INVALID = -2

    /** Directives recognised as OpenVPN configuration directives. */
    private val KNOWN_DIRECTIVES = setOf(
        "client0", "client", "remote", "proto", "dev", "ca", "cert", "key",
        "tls-crypt", "tls-crypt-v2", "tls-auth", "cipher", "data-cipher",
        "comp-lzo", "auth", "auth-user-pass", "ns-cert-type", "remote-cert-tls",
        "keepalive", "ping", "port", "resolv-retry", "noblend", "script-security",
        "pull", "route", "ifconfig", "push", "setenv", "insecure",
    )

    fun prepare(configBase64: String?): PreparedOpenvpnConfig {
        if (configBase64.isNullOrBlank()) {
            return PreparedOpenvpnConfig(ConfigPreparationStatus.Missing)
        }

        val decoded = decodeBase64(configBase64)
            ?: return PreparedOpenvpnConfig(
                ConfigPreparationStatus.Invalid("The published configuration could not be decoded."),
            )

        val configuration = String(decoded, Charsets.UTF_8)
        if (configuration.isBlank()) {
            return PreparedOpenvpnConfig(ConfigPreparationStatus.Invalid("The published configuration is empty."))
        }

        val directives = parseDirectives(configuration)
        if (directives.none { it.name in KNOWN_DIRECTIVES }) {
            return PreparedOpenvpnConfig(
                ConfigPreparationStatus.Invalid("The published value does not look like an OpenVPN configuration."),
            )
        }

        // The native OpenVPN 3 core reads the singular `cipher` directive for the
        // data channel and ignores the plural `data-ciphers`, so the published
        // configuration is passed through verbatim; no directive is rewritten.
        val prepared = configuration

        val remote = directives.firstOrNull { it.name == "remote" }
            ?: return PreparedOpenvpnConfig(
                status = ConfigPreparationStatus.Unsupported("The configuration does not publish a remote endpoint."),
                configuration = prepared,
            )

        return PreparedOpenvpnConfig(
            status = ConfigPreparationStatus.Available,
            configuration = prepared,
            remoteEndpoint = remote.arguments.firstOrNull(),
            remotePort = remote.arguments.getOrNull(1)?.toIntOrNull(),
        )
    }

    private data class Directive(val name: String, val arguments: List<String>)

    private fun parseDirectives(configuration: String): List<Directive> {
        return configuration.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith(";") }
            .mapNotNull { line ->
                val tokens = line.split(Regex("\\s+"))
                val name = tokens.firstOrNull()?.lowercase() ?: return@mapNotNull null
                Directive(name = name, arguments = tokens.drop(1))
            }
            .toList()
    }

    private fun decodeBase64(input: String): ByteArray? {
        val cleaned = input.filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) {
            return ByteArray(0)
        }
        if (cleaned.length % 4 != 0) {
            return null
        }

        val output = ArrayList<Byte>(cleaned.length / 4 * 3)
        var index = 0
        while (index < cleaned.length) {
            val isLastGroup = index == cleaned.length - 4
            val a = symbolValue(cleaned[index])
            val b = symbolValue(cleaned[index + 1])
            val c = symbolValue(cleaned[index + 2])
            val d = symbolValue(cleaned[index + 3])

            if (a !in 0..63 || b !in 0..63) {
                return null
            }
            if (c == INVALID || d == INVALID) {
                return null
            }
            if (!isLastGroup && (c == PADDING || d == PADDING)) {
                return null
            }
            if (c == PADDING && d != PADDING) {
                return null
            }

            output += (((a shl 2) or (b ushr 4)).toByte())
            if (c in 0..63) {
                output += (((b and 15) shl 4) or (c ushr 2)).toByte()
            }
            if (d in 0..63) {
                output += (((c and 3) shl 6) or d).toByte()
            }
            index += 4
        }

        val result = ByteArray(output.size)
        for (position in output.indices) {
            result[position] = output[position]
        }
        return result
    }

    private fun symbolValue(char: Char): Int {
        if (char == '=') {
            return PADDING
        }
        val value = ALPHABET.indexOf(char)
        return if (value >= 0) value else INVALID
    }
}