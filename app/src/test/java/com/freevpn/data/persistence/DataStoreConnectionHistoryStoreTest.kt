package com.freevpn.data.persistence

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.freevpn.data.reliability.FailureRecord
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Exercises the real DataStore Preferences history store against a temporary
 * file, covering persistence, per-server clearing and corrupt-data handling
 * without an Android device.
 *
 * The stored key is re-declared here so malformed persisted bytes can be written
 * directly, proving a damaged record yields an empty list instead of a crash.
 */
class DataStoreConnectionHistoryStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val storedKey = stringPreferencesKey("connection_failure_history")

    private fun newStore(file: File = tempFolder.newFile("connection_history.preferences_pb")) =
        DataStoreConnectionHistoryStore(PreferenceDataStoreFactory.create(produceFile = { file }))

    @Test
    fun `load returns an empty history when nothing was stored`() = runBlocking {
        assertTrue(newStore().load().isEmpty())
    }

    @Test
    fun `append then load round-trips id, timestamp and reason`() = runBlocking {
        val store = newStore()
        val record = FailureRecord(serverId = "203.0.113.10", timestampMillis = 1_700_000_000_000L, reason = "CONNECTION_FAILED")
        assertTrue(store.append(record))

        assertEquals(listOf(record), store.load())
    }

    @Test
    fun `records keep insertion order so the newest failure is last`() = runBlocking {
        val store = newStore()
        store.append(FailureRecord("a", 1_000L, "AUTH_FAILED"))
        store.append(FailureRecord("a", 2_000L, "INVALID_CONFIG"))
        store.append(FailureRecord("b", 3_000L, "CONNECTION_FAILED"))

        assertEquals(
            listOf(
                FailureRecord("a", 1_000L, "AUTH_FAILED"),
                FailureRecord("a", 2_000L, "INVALID_CONFIG"),
                FailureRecord("b", 3_000L, "CONNECTION_FAILED"),
            ),
            store.load(),
        )
    }

    @Test
    fun `history survives a simulated app restart`() = runBlocking {
        val file = tempFolder.newFile("connection_history.preferences_pb")
        val store = newStore(file)
        store.append(FailureRecord("198.51.100.7", 42L, "CONNECTION_FAILED"))

        // DataStore forbids two active stores on one file, so the persisted bytes
        // are copied to stand in for a freshly launched app instance.
        val restartFile = tempFolder.newFile("restart.preferences_pb")
        restartFile.writeBytes(file.readBytes())

        assertEquals(listOf(FailureRecord("198.51.100.7", 42L, "CONNECTION_FAILED")), newStore(restartFile).load())
    }

    @Test
    fun `clearing one server leaves the other servers untouched`() = runBlocking {
        val store = newStore()
        store.append(FailureRecord("a", 1_000L, "CONNECTION_FAILED"))
        store.append(FailureRecord("b", 2_000L, "AUTH_FAILED"))
        store.clear("a")

        assertEquals(listOf(FailureRecord("b", 2_000L, "AUTH_FAILED")), store.load())
    }

    @Test
    fun `clearing everything removes the whole history`() = runBlocking {
        val store = newStore()
        store.append(FailureRecord("a", 1_000L, "CONNECTION_FAILED"))
        store.append(FailureRecord("b", 2_000L, "AUTH_FAILED"))
        assertTrue(store.clear())

        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `a server never stays blacklisted once its records are cleared`() = runBlocking {
        val store = newStore()
        store.append(FailureRecord("a", 1_000L, "CONNECTION_FAILED"))
        store.append(FailureRecord("a", 2_000L, "CONNECTION_FAILED"))
        store.clear("a")

        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `unreadable store bytes yield an empty history instead of crashing`() = runBlocking {
        val file = tempFolder.newFile("connection_history.preferences_pb")
        file.writeBytes(byteArrayOf(0xFF.toByte(), 0x00.toByte(), 0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()))

        assertTrue(newStore(file).load().isEmpty())
    }

    @Test
    fun `malformed persisted lines are dropped while intact records survive`() = runBlocking {
        val dataStore = PreferenceDataStoreFactory.create(
            produceFile = { tempFolder.newFile("malformed.preferences_pb") }
        )
        val intact = FailureRecord("a", 1_000L, "CONNECTION_FAILED")
        val encoded = "too-few-fields" +
            "\u001E" + "a\u001Fnot-a-number\u001FCONNECTION_FAILED" +
            "\u001E" + "\u001F1234\u001FCONNECTION_FAILED" +
            "\u001E" + "${intact.serverId}\u001F${intact.timestampMillis}\u001F${intact.reason}"

        dataStore.edit { preferences -> preferences[storedKey] = encoded }

        assertEquals(listOf(intact), DataStoreConnectionHistoryStore(dataStore).load())
    }
}