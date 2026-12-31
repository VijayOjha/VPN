package com.freevpn.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Validation rules for the test tunnel configuration.
 *
 * The default configuration is narrow and safe: it routes only the
 * 10.100.0.0/24 subnet, never a default route, and keeps DNS outside the
 * routes so name resolution stays on the physical network. Invalid inputs
 * (blank session, bad IPv4, bad prefix, empty routes, malformed CIDR) are
 * rejected, and a default route is explicitly refused.
 */
class TunnelConfigurationTest {

    @Test
    fun `the default configuration is valid`() {
        val config = TunnelConfiguration.testDefault()
        assertEquals(emptyList<String>(), config.validate())
    }

    @Test
    fun `the default configuration never routes a default route`() {
        val config = TunnelConfiguration.testDefault()
        assertTrue(config.routes.none { it == "0.0.0.0/0" })
    }

    @Test
    fun `a default route is rejected`() {
        val config = TunnelConfiguration(
            sessionName = "Bad",
            interfaceAddress = "10.100.0.2",
            interfacePrefixLength = 24,
            routes = listOf("0.0.0.0/0"),
            dnsServers = listOf("8.8.8.8"),
            mtu = 1280,
        )
        assertTrue(config.validate().any { it.contains("default route") })
    }

    @Test
    fun `a blank session name is rejected`() {
        val config = TunnelConfiguration(
            sessionName = "",
            interfaceAddress = "10.100.0.2",
            interfacePrefixLength = 24,
            routes = listOf("10.100.0.0/24"),
            dnsServers = listOf("8.8.8.8"),
            mtu = 1280,
        )
        assertTrue(config.validate().any { it.contains("session name") })
    }

    @Test
    fun `an invalid interface address is rejected`() {
        val config = TunnelConfiguration(
            sessionName = "Bad",
            interfaceAddress = "not-an-ip",
            interfacePrefixLength = 24,
            routes = listOf("10.100.0.0/24"),
            dnsServers = listOf("8.8.8.8"),
            mtu = 1280,
        )
        assertTrue(config.validate().any { it.contains("interface address") })
    }

    @Test
    fun `an out-of-range prefix is rejected`() {
        val tooSmall = TunnelConfiguration(
            sessionName = "Bad",
            interfaceAddress = "10.100.0.2",
            interfacePrefixLength = 0,
            routes = listOf("10.100.0.0/24"),
            dnsServers = listOf("8.8.8.8"),
            mtu = 1280,
        )
        assertTrue(tooSmall.validate().any { it.contains("prefix") })

        val tooLarge = tooSmall.copy(interfacePrefixLength = 129)
        assertTrue(tooLarge.validate().any { it.contains("prefix") })
    }

    @Test
    fun `empty routes are rejected`() {
        val config = TunnelConfiguration(
            sessionName = "Bad",
            interfaceAddress = "10.100.0.2",
            interfacePrefixLength = 24,
            routes = emptyList(),
            dnsServers = listOf("8.8.8.8"),
            mtu = 1280,
        )
        assertTrue(config.validate().any { it.contains("route") })
    }

    @Test
    fun `a malformed route CIDR is rejected`() {
        val config = TunnelConfiguration(
            sessionName = "Bad",
            interfaceAddress = "10.100.0.2",
            interfacePrefixLength = 24,
            routes = listOf("10.100.0.0/not-a-prefix"),
            dnsServers = listOf("8.8.8.8"),
            mtu = 1280,
        )
        assertTrue(config.validate().any { it.contains("CIDR") })
    }

    @Test
    fun `an invalid DNS server is rejected`() {
        val config = TunnelConfiguration(
            sessionName = "Bad",
            interfaceAddress = "10.100.0.2",
            interfacePrefixLength = 24,
            routes = listOf("10.100.0.0/24"),
            dnsServers = listOf("not-an-ip"),
            mtu = 1280,
        )
        assertTrue(config.validate().any { it.contains("DNS server") })
    }

    @Test
    fun `an out-of-range MTU is rejected`() {
        val tooSmall = TunnelConfiguration(
            sessionName = "Bad",
            interfaceAddress = "10.100.0.2",
            interfacePrefixLength = 24,
            routes = listOf("10.100.0.0/24"),
            dnsServers = listOf("8.8.8.8"),
            mtu = 0,
        )
        assertTrue(tooSmall.validate().any { it.contains("MTU") })

        val tooLarge = tooSmall.copy(mtu = 90000)
        assertTrue(tooLarge.validate().any { it.contains("MTU") })
    }
}
