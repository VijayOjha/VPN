package com.freevpn.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the tun line protocol against a fake platform target: no Android
 * APIs are touched, so the parser is checked on the JVM.
 */
class OvpnTunPropertiesTest {

    private class RecordingTarget : OvpnTunProperties.TunTarget {
        val sessions = mutableListOf<String>()
        val mtus = mutableListOf<Int>()
        val addresses = mutableListOf<String>()
        val routes = mutableListOf<String>()
        val excludedRoutes = mutableListOf<String>()
        val dnsServers = mutableListOf<String>()
        val dnsDomains = mutableListOf<String>()
        val ignored = mutableListOf<String>()

        override fun setSessionName(name: String) {
            sessions += name
        }

        override fun setMtu(mtu: Int) {
            mtus += mtu
        }

        override fun addAddress(address: String, prefixLength: Int) {
            addresses += "$address/$prefixLength"
        }

        override fun addRoute(address: String, prefixLength: Int) {
            routes += "$address/$prefixLength"
        }

        override fun addExcludedRoute(address: String, prefixLength: Int) {
            excludedRoutes += "$address/$prefixLength"
        }

        override fun addDnsServer(server: String) {
            dnsServers += server
        }

        override fun addSearchDomain(domain: String) {
            dnsDomains += domain
        }

        override fun ignore(description: String) {
            ignored += description
        }
    }

    @Test
    fun appliesIpv4AddressRouteMtuAndSession() {
        val target = RecordingTarget()
        OvpnTunProperties.apply(target, "address 10.100.0.2/24 gw 10.100.0.1 ipv6 0 net30 0")
        OvpnTunProperties.apply(target, "route 10.100.0.0/24 metric 1 ipv6 0")
        OvpnTunProperties.apply(target, "mtu 1500")
        OvpnTunProperties.apply(target, "session_name FreeVPN")

        assertEquals(listOf("10.100.0.2/24"), target.addresses)
        assertEquals(listOf("10.100.0.0/24"), target.routes)
        assertEquals(listOf(1500), target.mtus)
        assertEquals(listOf("FreeVPN"), target.sessions)
        assertTrue(target.ignored.isEmpty())
    }

    @Test
    fun sessionNameKeepsInnerSpaces() {
        val target = RecordingTarget()
        OvpnTunProperties.apply(target, "session_name Free VPN session")
        assertEquals(listOf("Free VPN session"), target.sessions)
    }

    @Test
    fun ipv6AddressAndRouteAreDroppedNotMisapplied() {
        val target = RecordingTarget()
        OvpnTunProperties.apply(target, "address fe80::1/64 gw fe80::2 ipv6 1 net30 0")
        OvpnTunProperties.apply(target, "route 2001:db8::/32 metric 1 ipv6 1")

        assertTrue(target.addresses.isEmpty())
        assertTrue(target.routes.isEmpty())
        assertEquals(2, target.ignored.size)
    }

    @Test
    fun malformedCidrIsIgnored() {
        val target = RecordingTarget()
        OvpnTunProperties.apply(target, "address 10.100.0.2/33 gw 10.100.0.1 ipv6 0 net30 0")
        OvpnTunProperties.apply(target, "route not-a-cidr metric 1 ipv6 0")

        assertTrue(target.addresses.isEmpty())
        assertTrue(target.routes.isEmpty())
        assertEquals(2, target.ignored.size)
    }

    @Test
    fun parsesDnsServersAndSearchDomains() {
        val target = RecordingTarget()
        OvpnTunProperties.apply(target, "dns servers 1.1.1.1,8.8.8.8 domains example.com,test.example")

        assertEquals(listOf("1.1.1.1", "8.8.8.8"), target.dnsServers)
        assertEquals(listOf("example.com", "test.example"), target.dnsDomains)
        assertTrue(target.ignored.isEmpty())
    }

    @Test
    fun invalidDnsServerIsIgnoredWhileGoodOnesApply() {
        val target = RecordingTarget()
        OvpnTunProperties.apply(target, "dns servers 8.8.8.8,not-an-ip domains example.com")

        assertEquals(listOf("8.8.8.8"), target.dnsServers)
        assertEquals(listOf("example.com"), target.dnsDomains)
        assertEquals(listOf("dns server not-an-ip"), target.ignored)
    }

    @Test
    fun appliesIpv4ExcludedRouteAndDropsIpv6One() {
        val target = RecordingTarget()
        OvpnTunProperties.apply(target, "exclude_route 10.0.0.0/8 metric 1 ipv6 0")
        OvpnTunProperties.apply(target, "exclude_route 2001:db8::/32 metric 1 ipv6 1")

        assertEquals(listOf("10.0.0.0/8"), target.excludedRoutes)
        assertEquals(listOf("exclude_route 2001:db8::/32 metric 1 ipv6 1"), target.ignored)
    }

    @Test
    fun unsupportedPropertiesAreReportedNotInvented() {
        val target = RecordingTarget()
        OvpnTunProperties.apply(target, "remote 203.0.113.5 ipv6 0")
        OvpnTunProperties.apply(target, "route_metric 1")
        OvpnTunProperties.apply(target, "reroute_gw ipv4 1 ipv6 0 flags 0")
        OvpnTunProperties.apply(target, "allow_family 2 allow 1")
        OvpnTunProperties.apply(target, "allow_local_dns 1")

        assertEquals(
            listOf("remote", "route_metric", "reroute_gw", "allow_family", "allow_local_dns"),
            target.ignored,
        )
    }

    @Test
    fun blankAndUnknownLinesAreIgnored() {
        val target = RecordingTarget()
        OvpnTunProperties.apply(target, "")
        OvpnTunProperties.apply(target, "   ")
        OvpnTunProperties.apply(target, "something_else 1")

        assertEquals(1, target.ignored.size)
        assertEquals("something_else 1", target.ignored.first())
    }

    @Test
    fun ipv6DnsServerIsIgnoredWhileIpv4ServersApply() {
        val target = RecordingTarget()
        OvpnTunProperties.apply(target, "dns servers 2001:db8::1,8.8.8.8 domains example.com")

        assertEquals(listOf("8.8.8.8"), target.dnsServers)
        assertEquals(listOf("example.com"), target.dnsDomains)
        assertEquals(listOf("dns server 2001:db8::1"), target.ignored)
    }

    @Test
    fun ipv6CidrWithoutIpv6FlagIsStillRejected() {
        val target = RecordingTarget()
        // No ipv6 flag present: the IPv6 literals must still not be misapplied
        // as IPv4 (defense in depth for parseCidr's IPv4 check).
        OvpnTunProperties.apply(target, "route 2001:db8::/32 metric 1")
        OvpnTunProperties.apply(target, "address 2001:db8::1/64 gw 2001:db8::2 net30 0")

        assertTrue(target.routes.isEmpty())
        assertTrue(target.addresses.isEmpty())
        assertEquals(2, target.ignored.size)
    }

    @Test
    fun allDnsServersRejectedApplyNothing() {
        val target = RecordingTarget()
        // No usable IPv4 DNS: every entry is rejected, so no DNS server is
        // applied and the whole dns line is reported unsupported. This is the
        // "no usable DNS" state the connected notification must disclose.
        OvpnTunProperties.apply(target, "dns servers 2001:db8::1,not-an-ip")

        assertTrue(target.dnsServers.isEmpty())
        assertEquals(
            listOf("dns server 2001:db8::1", "dns server not-an-ip", "dns"),
            target.ignored,
        )
    }
}