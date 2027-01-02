package com.freevpn.data

import com.freevpn.data.model.ServerListResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the multi-source seam: servers from every source merge, a failing
 * source is isolated, duplicates collapse, and a single source keeps the
 * original behaviour. Nothing touches the network.
 */
class VpnRepositoryAggregationTest {

    private class StubSource(private val raw: String? = null, private val error: Exception? = null) : PublicServerSource {
        override suspend fun fetchRawList(): String {
            if (error != null) throw error
            return raw ?: ""
        }
    }

    private fun fixture(ip: String, country: String, code: String): String = listOf(
        "*vpn_servers",
        "#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64",
        "host-$ip.openvpn.vpngate.net,$ip,2450,26,1146273848,$country,$code,10,5644786153,1,1,OpenVPN,,m,CFGDATA",
        "*",
    ).joinToString("\n")

    @Test
    fun `servers from every source are merged`() = runBlocking {
        val repository = VpnRepository(
            source = StubSource(fixture("219.100.37.177", "Japan", "JP")),
            extraSources = listOf(StubSource(fixture("203.0.113.9", "France", "FR"))),
        )
        val result = repository.refreshServers()
        assertTrue(result is ServerListResult.Success)
        val ids = (result as ServerListResult.Success).servers.map { it.id }
        assertEquals(2, ids.size)
        assertTrue(ids.contains("219.100.37.177"))
        assertTrue(ids.contains("203.0.113.9"))
    }

    @Test
    fun `a failing extra source is isolated and the healthy source still succeeds`() = runBlocking {
        val repository = VpnRepository(
            source = StubSource(fixture("219.100.37.177", "Japan", "JP")),
            extraSources = listOf(StubSource(error = java.io.IOException("offline"))),
        )
        val result = repository.refreshServers()
        assertTrue(result is ServerListResult.Success)
        assertEquals(listOf("219.100.37.177"), (result as ServerListResult.Success).servers.map { it.id })
    }

    @Test
    fun `all sources failing reports a failure`() = runBlocking {
        val repository = VpnRepository(
            source = StubSource(error = java.io.IOException("offline")),
            extraSources = listOf(StubSource(error = java.io.IOException("offline"))),
        )
        val result = repository.refreshServers()
        assertTrue(result is ServerListResult.Failure)
        assertEquals("offline", (result as ServerListResult.Failure).message)
    }

    @Test
    fun `duplicate ids across sources are merged once`() = runBlocking {
        val repository = VpnRepository(
            source = StubSource(fixture("219.100.37.177", "Japan", "JP")),
            extraSources = listOf(StubSource(fixture("219.100.37.177", "Japan", "JP"))),
        )
        val result = repository.refreshServers()
        assertTrue(result is ServerListResult.Success)
        assertEquals(1, (result as ServerListResult.Success).servers.size)
    }

    @Test
    fun `no extra sources keeps the single-source behavior`() = runBlocking {
        val repository = VpnRepository(source = StubSource(fixture("219.100.37.177", "Japan", "JP")))
        val result = repository.refreshServers()
        assertTrue(result is ServerListResult.Success)
        assertEquals(1, (result as ServerListResult.Success).servers.size)
    }
}