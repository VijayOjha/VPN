package com.freevpn.data

import com.freevpn.data.model.ServerListResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the VPNGate list parser.
 *
 * Fixtures mirror the published format (control lines, `#` header, data rows,
 * terminating `*`) so no network access is required.
 */
class VpnServerParserTest {

    private val header = "#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort," +
        "NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64"

    private val validRow =
        "public-vpn-182.openvpn.vpngate.net,219.100.37.177,2450,26,1146273848,Japan,JP," +
            "10,5644786153,29819023,34667945182,OpenVPN,,Public VPN Servers in Japan,QU9OCONFIGDATA"

    private fun fixture(vararg rows: String): String =
        listOf("*vpn_servers", header, *rows, "*").joinToString("\n")

    @Test
    fun `parses a valid published row into a server`() {
        val servers = VpnServerParser.parse(fixture(validRow))

        assertEquals(1, servers.size)
        val server = servers.first()
        assertEquals("public-vpn-182.openvpn.vpngate.net", server.displayName)
        assertEquals("219.100.37.177", server.ipAddress)
        assertEquals("Japan", server.country)
        assertEquals("JP", server.countryCode)
        assertEquals(26, server.pingMillis)
        assertEquals(10, server.vpnSessions)
        assertEquals(5644786153L, server.uptimeMillis)
        assertEquals("OpenVPN", server.protocol)
        assertEquals("QU9OCONFIGDATA", server.openvpnConfigBase64)
    }

    @Test
    fun `converts raw speed into Mbps`() {
        val server = VpnServerParser.parse(fixture(validRow)).first()
        // Published speed is in bits per second: 1146273848 -> ~1146.27 Mbps.
        assertEquals(1146.27, server.speedMbps!!, 0.01)
    }

    @Test
    fun `keeps every published server in order and skips control lines`() {
        val rows = listOf(
            "public-vpn-182.openvpn.vpngate.net,219.100.37.177,2450,26,1146273848,Japan,JP,10,1,1,1,OpenVPN,,m,CFG",
            "public-vpn-183.openvpn.vpngate.net,219.100.36.170,2380,30,900000000,Netherlands,NL,5,2,2,2,OpenVPN,,m,CFG",
        )
        val servers = VpnServerParser.parse(fixture(*rows.toTypedArray()))

        assertEquals(2, servers.size)
        assertEquals("219.100.37.177", servers[0].ipAddress)
        assertEquals("219.100.36.170", servers[1].ipAddress)
    }

    @Test
    fun `returns an empty list when only control lines are published`() {
        assertTrue(VpnServerParser.parse(fixture()).isEmpty())
        assertTrue(VpnServerParser.parse("").isEmpty())
        assertTrue(VpnServerParser.parse("   ").isEmpty())
    }

    @Test
    fun `drops rows with too few columns`() {
        val servers = VpnServerParser.parse(fixture("public-vpn-182,219.100.37.177,2450"))
        assertTrue(servers.isEmpty())
    }

    @Test
    fun `drops rows whose IP address is not a valid IPv4 address`() {
        val badIp = "public-vpn-999.openvpn.vpngate.net,256.300.1.1,2450,26,1146273848,Japan,JP,10,1,1,1,OpenVPN,,m,CFG"
        val emptyIp = "public-vpn-000.openvpn.vpngate.net,,,2450,26,1146273848,Japan,JP,10,1,1,1,OpenVPN,,m,CFG"
        assertTrue(VpnServerParser.parse(fixture(badIp, emptyIp)).isEmpty())
    }

    @Test
    fun `removes duplicate IP addresses`() {
        val rows = listOf(
            "public-vpn-182.openvpn.vpngate.net,219.100.37.177,2450,26,1146273848,Japan,JP,10,1,1,1,OpenVPN,,m,CFG",
            "public-vpn-182b.openvpn.vpngate.net,219.100.37.177,2400,28,900000000,Japan,JP,9,1,1,1,OpenVPN,,m,CFG",
        )
        val servers = VpnServerParser.parse(fixture(*rows.toTypedArray()))
        assertEquals(1, servers.size)
        assertEquals("public-vpn-182.openvpn.vpngate.net", servers.first().displayName)
    }

    @Test
    fun `leaves unpublished optional fields empty instead of inventing them`() {
        val row = "public-vpn-100.openvpn.vpngate.net,219.100.35.171,2000,,,,,,,,"
        val server = VpnServerParser.parse(fixture(row)).first()

        assertNull(server.pingMillis)
        assertNull(server.speedMbps)
        assertNull(server.vpnSessions)
        assertNull(server.uptimeMillis)
        assertNull(server.protocol)
        assertNull(server.openvpnConfigBase64)
        assertEquals("Unknown", server.country)
    }

    @Test
    fun `takes the config from the last field so commas in free text are tolerated`() {
        val row = "public-vpn-101.openvpn.vpngate.net,219.100.34.164,2000,12,500000000,Japan,JP,4,1,1,1," +
            "OpenVPN,,A note, with commas,QU9OCONFIGDATA"
        val server = VpnServerParser.parse(fixture(row)).first()
        assertEquals("OpenVPN", server.protocol)
        assertEquals("QU9OCONFIGDATA", server.openvpnConfigBase64)
    }

    @Test
    fun `falls back to the country long name when the short code is missing`() {
        val row = "public-vpn-102.openvpn.vpngate.net,219.100.33.157,2000,15,600000000,Romania,,,,,,,OpenVPN,,m,CFG"
        val server = VpnServerParser.parse(fixture(row)).first()
        assertEquals("Romania", server.country)
    }
}