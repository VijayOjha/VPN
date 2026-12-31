package com.freevpn.data

import com.freevpn.data.model.ServerListResult
import com.freevpn.data.model.VpnServer
import com.freevpn.data.persistence.ServerSelection
import com.freevpn.data.persistence.SelectedServerStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Persistence and reconciliation behaviour of the repository, driven by an
 * in-memory fake store so no DataStore or network is touched.
 */
class VpnRepositorySelectionTest {

    private class FakeStore(initial: ServerSelection? = null, private val corruptOnAccess: Boolean = false) :
        SelectedServerStore {
        var selection: ServerSelection? = initial
        var saveCount = 0
            private set
        var clearCount = 0
            private set

        override suspend fun save(selection: ServerSelection) {
            if (corruptOnAccess) throw IllegalStateException("store corrupted")
            saveCount++
            this.selection = selection
        }

        override suspend fun clear() {
            clearCount++
            selection = null
        }

        override suspend fun load(): ServerSelection? {
            if (corruptOnAccess) throw IllegalStateException("store corrupted")
            return selection
        }
    }

    private class StubSource(private val raw: String) : PublicServerSource {
        override suspend fun fetchRawList(): String = raw
    }

    private val fixture = listOf(
        "*vpn_servers",
        "#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64",
        "public-vpn-182.openvpn.vpngate.net,219.100.37.177,2450,26,1146273848,Japan,JP,10,5644786153,1,1,OpenVPN,,m,CFGDATA",
        "public-vpn-027.openvpn.vpngate.net,219.100.36.172,2400,24,987654321,Japan,JP,9,1111111111,1,1,OpenVPN,,m,CFGDATA",
        "*",
    ).joinToString("\n")

    private fun repositoryWith(store: SelectedServerStore?) =
        VpnRepository(source = StubSource(fixture), selectionStore = store)

    @Test
    fun `restore returns null when nothing is persisted`() = runBlocking {
        assertNull(repositoryWith(FakeStore()).restoreSelection())
    }

    @Test
    fun `restore returns null when the persisted record is corrupt`() = runBlocking {
        assertNull(repositoryWith(FakeStore(corruptOnAccess = true)).restoreSelection())
    }

    @Test
    fun `restore rebuilds identity only, with no published metrics`() = runBlocking {
        val store = FakeStore(
            ServerSelection(
                ipAddress = "219.100.37.177",
                hostName = "public-vpn-182.openvpn.vpngate.net",
                country = "Japan",
                countryCode = "JP",
            )
        )
        val restored = repositoryWith(store).restoreSelection()

        assertNotNull(restored)
        assertEquals("219.100.37.177", restored!!.ipAddress)
        assertEquals("public-vpn-182.openvpn.vpngate.net", restored.displayName)
        assertEquals("Japan", restored.country)
        assertEquals("JP", restored.countryCode)
        assertNull(restored.pingMillis)
        assertNull(restored.speedMbps)
        assertNull(restored.vpnSessions)
        assertNull(restored.uptimeMillis)
        assertNull(restored.openvpnConfigBase64)
    }

    @Test
    fun `restored selection falls back sensibly when optional identity fields are absent`() = runBlocking {
        val restored = repositoryWith(
            FakeStore(ServerSelection(ipAddress = "203.0.113.10", hostName = null, country = null, countryCode = null))
        ).restoreSelection()

        assertNotNull(restored)
        assertEquals("203.0.113.10", restored!!.displayName)
        assertEquals("Unknown", restored.country)
    }

    @Test
    fun `restored selection is marked published until a refresh proves otherwise`() = runBlocking {
        val repository = repositoryWith(
            FakeStore(ServerSelection(ipAddress = "219.100.37.177", hostName = null, country = null, countryCode = null))
        )
        repository.restoreSelection()

        assertTrue(repository.isSelectionPublished())
    }

    @Test
    fun `persistSelection stores identity and skips duplicate writes`() = runBlocking {
        val store = FakeStore()
        val repository = repositoryWith(store)
        val server = VpnServer(
            id = "219.100.37.177",
            displayName = "public-vpn-182.openvpn.vpngate.net",
            country = "Japan",
            countryCode = "JP",
            ipAddress = "219.100.37.177",
            pingMillis = 26,
        )

        repository.persistSelection(server)
        assertEquals(1, store.saveCount)

        repository.persistSelection(server)
        assertEquals(1, store.saveCount)

        assertEquals("219.100.37.177", store.selection?.ipAddress)
        assertEquals("public-vpn-182.openvpn.vpngate.net", store.selection?.hostName)
    }

    @Test
    fun `persistSelection tolerates a broken store`() = runBlocking {
        val repository = repositoryWith(FakeStore(corruptOnAccess = true))
        repository.persistSelection(VpnServer(id = "203.0.113.10", displayName = "x", country = "Y"))
        assertNull(repository.currentServer().let { null })
    }

    @Test
    fun `clearSelection drops memory selection and store record`() = runBlocking {
        val store = FakeStore(ServerSelection(ipAddress = "219.100.37.177", hostName = null, country = null, countryCode = null))
        val repository = repositoryWith(store)
        repository.restoreSelection()

        repository.clearSelection()

        assertNull(repository.currentServer())
        assertEquals(1, store.clearCount)
        assertNull(store.selection)
    }

    @Test
    fun `reconcile replaces the selection with the fresh entry when the address still matches`() = runBlocking {
        val repository = repositoryWith(FakeStore())
        repository.selectServer(
            VpnServer(id = "219.100.37.177", displayName = "old label", country = "Japan", pingMillis = 999)
        )

        val servers = (repository.refreshServers() as ServerListResult.Success).servers
        repository.reconcileSelection(servers)

        assertTrue(repository.isSelectionPublished())
        assertEquals("219.100.37.177", repository.currentServer()!!.id)
        assertEquals(26, repository.currentServer()!!.pingMillis)
    }

    @Test
    fun `reconcile falls back to hostname when the published address changed`() = runBlocking {
        val repository = repositoryWith(FakeStore())
        repository.selectServer(
            VpnServer(id = "old-id", displayName = "public-vpn-182.openvpn.vpngate.net", country = "Japan")
        )

        repository.reconcileSelection(
            listOf(
                VpnServer(id = "new-id", displayName = "public-vpn-182.openvpn.vpngate.net", country = "Japan", ipAddress = "203.0.113.5"),
            )
        )

        assertTrue(repository.isSelectionPublished())
        assertEquals("new-id", repository.currentServer()!!.id)
    }

    @Test
    fun `reconcile falls back to published address when the hostname changed`() = runBlocking {
        val repository = repositoryWith(FakeStore())
        repository.selectServer(
            VpnServer(id = "old-id", displayName = "renamed", country = "Japan", ipAddress = "219.100.37.177")
        )

        repository.reconcileSelection(
            listOf(VpnServer(id = "fresh-id", displayName = "public-vpn-182", country = "Japan", ipAddress = "219.100.37.177"))
        )

        assertTrue(repository.isSelectionPublished())
        assertEquals("fresh-id", repository.currentServer()!!.id)
    }

    @Test
    fun `reconcile keeps the selection but marks it unpublished when nothing matches`() = runBlocking {
        val repository = repositoryWith(FakeStore())
        repository.selectServer(
            VpnServer(id = "removed-server", displayName = "gone", country = "Japan")
        )

        repository.reconcileSelection(
            listOf(VpnServer(id = "219.100.36.172", displayName = "public-vpn-027", country = "Japan"))
        )

        assertFalse(repository.isSelectionPublished())
        assertEquals("removed-server", repository.currentServer()!!.id)
    }

    @Test
    fun `reconcile never substitutes another server for a lost selection`() = runBlocking {
        val repository = repositoryWith(FakeStore())
        repository.selectServer(VpnServer(id = "lost", displayName = "lost", country = "X"))
        repository.reconcileSelection(emptyList())

        assertEquals("lost", repository.currentServer()!!.displayName)
        assertFalse(repository.isSelectionPublished())
    }

    @Test
    fun `reconcile with no selection is a no-op`() = runBlocking {
        val repository = repositoryWith(FakeStore())
        repository.reconcileSelection(
            listOf(VpnServer(id = "any", displayName = "any", country = "X"))
        )
        assertNull(repository.currentServer())
        assertTrue(repository.isSelectionPublished())
    }

    @Test
    fun `repository without a store keeps selection in memory only`() = runBlocking {
        val repository = repositoryWith(null)

        assertNull(repository.restoreSelection())
        repository.selectServer(VpnServer(id = "mem", displayName = "mem", country = "X"))
        repository.persistSelection(VpnServer(id = "mem", displayName = "mem", country = "X"))
        repository.clearSelection()

        assertNull(repository.currentServer())
    }
}