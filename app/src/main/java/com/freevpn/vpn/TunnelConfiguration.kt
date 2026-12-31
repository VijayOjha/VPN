package com.freevpn.vpn

/**
 * Immutable description of the test tunnel handed to [TestTunnel].
 *
 * Safety rules enforced by [validate]:
 *  - a default route (0.0.0.0/0) is rejected outright: it would capture every
 *    packet and black-hole the device's traffic into an unimplemented engine,
 *  - routes, addresses and DNS servers must be well-formed IPv4,
 *  - the session name must be present so the tunnel is identifiable in logs.
 *
 * The default configuration captures only the 10.100.0.0/24 test subnet, so
 * ordinary internet traffic never enters the tunnel. Its DNS server (8.8.8.8)
 * lies outside those routes, which keeps name resolution working over the
 * physical network instead of black-holing it.
 */
data class TunnelConfiguration(
    val sessionName: String,
    val interfaceAddress: String,
    val interfacePrefixLength: Int,
    val routes: List<String>,
    val dnsServers: List<String>,
    val mtu: Int,
) {
    /** Human-readable problems; an empty list means the configuration is usable. */
    fun validate(): List<String> {
        val errors = mutableListOf<String>()

        if (sessionName.isBlank()) {
            errors += "session name must not be blank"
        }
        if (!isIpv4(interfaceAddress)) {
            errors += "interface address is not a valid IPv4 address: $interfaceAddress"
        }
        if (interfacePrefixLength !in 1..32) {
            errors += "interface prefix length must be between 1 and 32"
        }
        if (routes.isEmpty()) {
            errors += "at least one route is required"
        }
        for (route in routes) {
            val parsed = parseCidr(route)
            when {
                parsed == null -> errors += "route is not a valid IPv4 CIDR: $route"
                parsed.first == "0.0.0.0" && parsed.second == 0 ->
                    errors += "default route 0.0.0.0/0 is not allowed in the test tunnel"
            }
        }
        for (dns in dnsServers) {
            if (!isIpv4(dns)) {
                errors += "DNS server is not a valid IPv4 address: $dns"
            }
        }
        if (mtu !in 1..9000) {
            errors += "MTU must be between 1 and 9000"
        }
        return errors
    }

    companion object {
        /**
         * The test-only tunnel used by this foundation task: a narrow private
         * subnet, a public resolver outside the routes, and a descriptive
         * session name. No real traffic is routed and no encryption is claimed.
         */
        fun testDefault(): TunnelConfiguration = TunnelConfiguration(
            sessionName = "FreeVPN-TestTunnel",
            interfaceAddress = "10.100.0.2",
            interfacePrefixLength = 24,
            routes = listOf("10.100.0.0/24"),
            dnsServers = listOf("8.8.8.8"),
            mtu = 1280,
        )

        /** Parses "a.b.c.d/nn"; null when malformed or out of range. */
        fun parseCidr(cidr: String): Pair<String, Int>? {
            val parts = cidr.split("/")
            if (parts.size != 2) return null
            val prefix = parts[1].toIntOrNull() ?: return null
            if (prefix !in 0..32) return null
            if (!isIpv4(parts[0])) return null
            return parts[0] to prefix
        }

        private fun isIpv4(value: String): Boolean {
            val octets = value.split(".")
            if (octets.size != 4) return false
            return octets.all { octet ->
                octet.matches(Regex("0|[1-9][0-9]{0,2}")) && octet.toInt() <= 255
            }
        }
    }
}