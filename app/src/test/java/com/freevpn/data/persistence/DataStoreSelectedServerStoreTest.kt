package com.freevpn.data.persistence

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Exercises the real DataStore Preferences store against a temporary file,
 * so save/load/clear and corrupted-data behaviour are covered without an
 * Android device.
 */
class DataStoreSelectedServerStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newStore(file: File = tempFolder.newFile("selected_server.preferences_pb")) =
        DataStoreSelectedServerStore(PreferenceDataStoreFactory.create(produceFile = { file }))

    @Test
    fun `load returns null when nothing was stored`() = runBlocking {
        assertNull(newStore().load())
    }

    @Test
    fun `save then load round-trips the full identity`() = runBlocking {
        val store = newStore()
        val selection = ServerSelection(
            ipAddress = "203.0.113.10",
            hostName = "public-vpn-182.openvpn.vpngate.net",
            country = "Japan",
            countryCode = "JP",
        )
        store.save(selection)

        assertEquals(selection, store.load())
    }

    @Test
    fun `selection survives on disk across a simulated app restart`() = runBlocking {
        val file = tempFolder.newFile("selected_server.preferences_pb")
        newStore(file).save(
            ServerSelection(ipAddress = "198.51.100.7", hostName = null, country = null, countryCode = null)
        )

        // DataStore forbids two active stores on one file, so the persisted
        // bytes are copied to stand in for a freshly launched app instance.
        val restartFile = tempFolder.newFile("restart.preferences_pb")
        restartFile.writeBytes(file.readBytes())

        val restored = newStore(restartFile).load()
        assertNotNull(restored)
        assertEquals("198.51.100.7", restored!!.ipAddress)
        assertNull(restored.hostName)
        assertNull(restored.country)
        assertNull(restored.countryCode)
    }

    @Test
    fun `clear removes the stored selection`() = runBlocking {
        val store = newStore()
        store.save(ServerSelection(ipAddress = "203.0.113.10", hostName = null, country = null, countryCode = null))
        store.clear()

        assertNull(store.load())
    }

    @Test
    fun `blank stored address is treated as no selection`() = runBlocking {
        val store = newStore()
        store.save(ServerSelection(ipAddress = "   ", hostName = null, country = null, countryCode = null))

        assertNull(store.load())
    }

    @Test
    fun `corrupted store file yields null instead of crashing`() = runBlocking {
        val file = tempFolder.newFile("selected_server.preferences_pb")
        file.writeBytes(byteArrayOf(0xFF.toByte(), 0x00.toByte(), 0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte(), 0x01.toByte(), 0x02.toByte()))

        assertNull(newStore(file).load())
    }
}