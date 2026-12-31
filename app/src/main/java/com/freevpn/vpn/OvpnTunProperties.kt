package com.freevpn.vpn

/**
 * Applies the tun property lines published by the native OpenVPN 3 core to an
 * Android tun builder.
 *
 * The native build has no JSON dependency, so properties arrive as flat
 * whitespace-separated lines:
 *   remote <addr> ipv6 <0|1>
 *   address <addr>/<prefix> gw <gateway> ipv6 <0|1> net30 <0|1>
 *   route <addr>/<prefix> metric <m> ipv6 <0|1>
 *   exclude_route <addr>/<prefix> metric <m> ipv6 <0|1>
 *   reroute_gw ipv4 <0|1> ipv6 <0|1> flags <f>
 *   route_metric <m>
 *   mtu <m>
 *   session_name <name>
 *   allow_family <family> allow <0|1>
 *   allow_local_dns <0|1>
 *   dns servers <a,b,...> domains <x,y,...>
 *
 * Android's VpnService.Builder expresses IPv4 addresses, IPv4 routes, excluded
 * IPv4 routes, MTU, session name, DNS servers and DNS search domains. It has no
 * route-metric, address-family, gateway-reroute, remote-endpoint or local-DNS
 * surface, so those lines are reported through [TunTarget.ignore] instead of
 * being translated into something the platform does not have, and IPv6
 * addresses/routes are dropped rather than misapplied as IPv4.
 *
 * Parsing lives here, away from Android, so it is unit-testable against a fake
 * [TunTarget]; [OvpnTunnel] supplies the real builder.
 */
object OvpnTunProperties {

    /** Platform capabilities the parser uses; implemented by the tun owner. */
    interface TunTarget {
        fun setSessionName(name: String)
        fun setMtu(mtu: Int)
        fun addAddress(address: String, prefixLength: Int)
        fun addRoute(address: String, prefixLength: Int)
        fun addExcludedRoute(address: String, prefixLength: Int)
        fun addDnsServer(server: String)
        fun addSearchDomain(domain: String)
        /** Property the platform cannot express; [description] is the raw line. */
        fun ignore(description: String)
    }

    private const val SESSION_PREFIX = "session_name"

    /** Properties with no Android equivalent; named so logs stay meaningful. */
    private val UNSUPPORTED = setOf(
        "remote",
        "route_metric",
        "reroute_gw",
        "allow_family",
        "allow_local_dns",
    )

    private val WHITESPACE = Regex("\\s+")

    fun apply(target: TunTarget, line: String) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return
        val tokens = trimmed.split(WHITESPACE)

        when (tokens.first()) {
            "mtu" -> {
                val mtu = number(tokens, 1)
                if (mtu != null) target.setMtu(mtu) else target.ignore(trimmed)
            }
            "session_name" -> {
                // The name may contain spaces, so the tail is kept verbatim.
                val name = trimmed.substringAfter(SESSION_PREFIX).trim()
                if (name.isEmpty()) target.ignore(trimmed) else target.setSessionName(name)
            }
            "address" -> {
                val cidr = ipv4(tokens)
                if (cidr != null) target.addAddress(cidr.first, cidr.second) else target.ignore(trimmed)
            }
            "route" -> {
                val cidr = ipv4(tokens)
                if (cidr != null) target.addRoute(cidr.first, cidr.second) else target.ignore(trimmed)
            }
            "exclude_route" -> {
                val cidr = ipv4(tokens)
                if (cidr != null) target.addExcludedRoute(cidr.first, cidr.second) else target.ignore(trimmed)
            }
            "dns" -> applyDns(target, tokens)
            else -> {
                if (tokens.first() in UNSUPPORTED) target.ignore(tokens.first())
                else target.ignore(trimmed)
            }
        }
    }

    private fun applyDns(target: TunTarget, tokens: List<String>) {
        val servers = value(tokens, "servers")
        val domains = value(tokens, "domains")
        var applied = false
        for (server in servers.split(",")) {
            val trimmed = server.trim()
            if (trimmed.isEmpty()) continue
            if (isIpv4(trimmed)) {
                target.addDnsServer(trimmed)
                applied = true
            } else {
                target.ignore("dns server $trimmed")
            }
        }
        for (domain in domains.split(",")) {
            val trimmed = domain.trim()
            if (trimmed.isEmpty()) continue
            target.addSearchDomain(trimmed)
            applied = true
        }
        if (!applied) target.ignore("dns")
    }

    /** "address/route" line: null when IPv6 or when the CIDR is malformed. */
    private fun ipv4(tokens: List<String>): Pair<String, Int>? {
        if (flag(tokens, "ipv6")) return null
        return parseCidr(tokens.getOrNull(1))
    }

    private fun flag(tokens: List<String>, name: String): Boolean {
        val index = tokens.indexOf(name)
        return index >= 0 && index + 1 < tokens.size && tokens[index + 1] == "1"
    }

    private fun number(tokens: List<String>, index: Int): Int? = tokens.getOrNull(index)?.toIntOrNull()

    private fun value(tokens: List<String>, key: String): String {
        val index = tokens.indexOf(key)
        return if (index >= 0 && index + 1 < tokens.size) tokens[index + 1] else ""
    }

    private fun parseCidr(raw: String?): Pair<String, Int>? {
        if (raw == null) return null
        val halves = raw.split("/")
        if (halves.size != 2) return null
        val prefix = halves[1].toIntOrNull() ?: return null
        if (prefix !in 0..32) return null
        if (!isIpv4(halves[0])) return null
        return halves[0] to prefix
    }

    private fun isIpv4(value: String): Boolean {
        val octets = value.split(".")
        if (octets.size != 4) return false
        return octets.all { octet ->
            octet.length in 1..3 &&
                octet.all { it.isDigit() } &&
                // No leading zeros: "01" is not a canonical octet.
                (octet.length == 1 || octet.first() != '0') &&
                octet.toInt() <= 255
        }
    }
}