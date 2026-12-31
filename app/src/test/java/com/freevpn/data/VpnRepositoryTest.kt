package com.freevpn.data

import com.freevpn.data.model.ServerListResult
import com.freevpn.data.model.VpnServer
import com.freevpn.data.reliability.ConnectionHistoryStore
import com.freevpn.data.reliability.FailureRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Repository tests using a stub source, so nothing touches the network.
 */
class VpnRepositoryTest {

    private class StubSource(private val raw: String? = null, private val error: Exception? = null) : PublicServerSource {
        var fetchCount = 0
            private set

        override suspend fun fetchRawList(): String {
            fetchCount++
            if (error != null) throw error
            return raw ?: ""
        }
    }

    /** In-memory history used to drive reliability ranking without DataStore. */
    private class StubHistory : ConnectionHistoryStore {
        val records = mutableListOf<FailureRecord>()

        override suspend fun load(): List<FailureRecord> = records.toList()

        override suspend fun append(record: FailureRecord): Boolean {
            records += record
            return true
        }

        override suspend fun clear(serverId: String): Boolean {
            records.removeAll { it.serverId == serverId }
            return true
        }

        override suspend fun clear(): Boolean {
            records.clear()
            return true
        }
    }

    /** History that always fails, to prove bookkeeping cannot break a connect. */
    private class ThrowingHistory : ConnectionHistoryStore {
        override suspend fun load(): List<FailureRecord> = throw IllegalStateException("store unavailable")

        override suspend fun append(record: FailureRecord): Boolean = throw IllegalStateException("store unavailable")

        override suspend fun clear(serverId: String): Boolean = throw IllegalStateException("store unavailable")

        override suspend fun clear(): Boolean = throw IllegalStateException("store unavailable")
    }

    private val fixture = listOf(
        "*vpn_servers",
        "#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64",
        "public-vpn-182.openvpn.vpngate.net,219.100.37.177,2450,26,1146273848,Japan,JP,10,5644786153,1,1,OpenVPN,,m,CFGDATA",
        "*",
    ).joinToString("\n")

    /** Two published servers with different uptime, so ranking is unambiguous. */
    private val twoServerFixture = listOf(
        "*vpn_servers",
        "#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64",
        "public-vpn-182.openvpn.vpngate.net,219.100.37.177,2450,26,1146273848,Japan,JP,10,5644786153,1,1,OpenVPN,,m,CFGDATA",
        "public-vpn-044.openvpn.vpngate.net,219.100.37.44,1500,60,512000000,France,FR,5,1000000000,1,1,OpenVPN,,m,CFGDATA",
        "*",
    ).joinToString("\n")

    @Test
    fun `refresh returns parsed servers`() = runBlocking {
        val repository = VpnRepository(source = StubSource(fixture))
        val result = repository.refreshServers()

        assertTrue(result is ServerListResult.Success)
        val servers = (result as ServerListResult.Success).servers
        assertEquals(1, servers.size)
        assertEquals("219.100.37.177", servers.first().ipAddress)
    }

    @Test
    fun `refresh reports an empty published list separately from a failure`() = runBlocking {
        val result = VpnRepository(source = StubSource("")).refreshServers()
        assertEquals(ServerListResult.Empty, result)
    }

    @Test
    fun `refresh reports a failure when fetching throws`() = runBlocking {
        val result = VpnRepository(source = StubSource(error = java.io.IOException("offline")))
            .refreshServers()

        assertTrue(result is ServerListResult.Failure)
        assertEquals("offline", (result as ServerListResult.Failure).message)
    }

    @Test
    fun `refresh falls back to a generic message when the error has none`() = runBlocking {
        val result = VpnRepository(source = StubSource(error = IllegalStateException()))
            .refreshServers()

        assertTrue(result is ServerListResult.Failure)
        assertEquals("Could not load the server list", (result as ServerListResult.Failure).message)
    }

    @Test
    fun `selection is held and visible through currentServer`() {
        val repository = VpnRepository(source = StubSource(fixture))
        assertNull(repository.currentServer())

        runBlocking {
            val servers = (repository.refreshServers() as ServerListResult.Success).servers
            repository.selectServer(servers.first())
        }

        val selected: VpnServer? = repository.currentServer()
        assertNotNull(selected)
        assertEquals("public-vpn-182.openvpn.vpngate.net", selected!!.displayName)
    }

    @Test
    fun `each refresh performs exactly one fetch`() = runBlocking {
        val source = StubSource(fixture)
        val repository = VpnRepository(source = source)

        repository.refreshServers()
        repository.refreshServers()

        assertEquals(2, source.fetchCount)
    }

    @Test
    fun `a recorded failure pushes a published server below clean ones`() = runBlocking {
        val history = StubHistory()
        val repository = VpnRepository(source = StubSource(twoServerFixture), historyStore = history)
        repository.refreshServers()
        repository.recordFailure("219.100.37.177", "CONNECTION_FAILED")

        val ranked = repository.rankedCandidates()
        assertEquals(listOf("219.100.37.44", "219.100.37.177"), ranked.map { it.id })
    }

    @Test
    fun `a successful connection clears the penalty so the server is trusted again`() = runBlocking {
        val history = StubHistory()
        val repository = VpnRepository(source = StubSource(twoServerFixture), historyStore = history)
        repository.refreshServers()
        repository.recordFailure("219.100.37.177", "CONNECTION_FAILED")
        repository.recordSuccess("219.100.37.177")

        val ranked = repository.rankedCandidates()
        assertEquals(listOf("219.100.37.177", "219.100.37.44"), ranked.map { it.id })
        assertTrue(history.records.isEmpty())
    }

    @Test
    fun `excluded ids are dropped so a retry walks down the list`() = runBlocking {
        val repository = VpnRepository(source = StubSource(twoServerFixture))
        repository.refreshServers()

        val remaining = repository.rankedCandidates(excludeIds = setOf("219.100.37.177"))
        assertEquals(listOf("219.100.37.44"), remaining.map { it.id })
    }

    @Test
    fun `excluding every published server yields no candidate rather than a substitute`() = runBlocking {
        val repository = VpnRepository(source = StubSource(twoServerFixture))
        repository.refreshServers()

        val remaining = repository.rankedCandidates(excludeIds = setOf("219.100.37.177", "219.100.37.44"))
        assertTrue(remaining.isEmpty())
    }

    @Test
    fun `ranking without a history store falls back to published quality`() = runBlocking {
        val repository = VpnRepository(source = StubSource(twoServerFixture))
        repository.refreshServers()
        repository.recordFailure("219.100.37.177", "CONNECTION_FAILED")

        assertEquals(
            listOf("219.100.37.177", "219.100.37.44"),
            repository.rankedCandidates().map { it.id },
        )
    }

    @Test
    fun `blank ids and a missing history store are never written`() = runBlocking {
        val history = StubHistory()
        val repository = VpnRepository(source = StubSource(twoServerFixture), historyStore = history)

        repository.recordFailure("", "CONNECTION_FAILED")
        repository.recordFailure(null, "CONNECTION_FAILED")
        repository.recordSuccess("")
        assertTrue(history.records.isEmpty())
    }

    @Test
    fun `a failing history store never breaks the connect bookkeeping`() = runBlocking {
        val repository = VpnRepository(
            source = StubSource(twoServerFixture),
            historyStore = ThrowingHistory(),
        )
        repository.refreshServers()

        repository.recordFailure("219.100.37.177", "CONNECTION_FAILED")
        repository.recordSuccess("219.100.37.177")
        assertTrue(repository.rankedCandidates().isNotEmpty())
    }

    @Test
    fun `a failed refresh keeps the previous published list for ranking`() = runBlocking {
        var raw: String? = twoServerFixture
        val repository = VpnRepository(
            source = object : PublicServerSource {
                override suspend fun fetchRawList(): String = raw ?: throw java.io.IOException("offline")
            }
        )
        repository.refreshServers()
        val first = repository.rankedCandidates().map { it.id }

        raw = null
        repository.refreshServers()

        assertEquals(first, repository.rankedCandidates().map { it.id })
    }
}