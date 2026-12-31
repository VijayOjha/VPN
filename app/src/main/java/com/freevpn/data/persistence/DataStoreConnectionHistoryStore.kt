package com.freevpn.data.persistence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.freevpn.data.reliability.ConnectionHistoryStore
import com.freevpn.data.reliability.FailureRecord
import kotlinx.coroutines.flow.first
import java.io.IOException

private val Context.connectionHistoryDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "connection_history",
)

private val KEY_FAILURES = stringPreferencesKey("connection_failure_history")

/** Separators that never appear in a server id or a reason label, so records
 *  round-trip losslessly without any platform encoding helper. */
private const val RECORD_SEPARATOR = "\u001E"
private const val FIELD_SEPARATOR = "\u001F"

/**
 * DataStore Preferences backed implementation of [ConnectionHistoryStore].
 *
 * Failures live in the app-private file `datastore/connection_history.preferences_datastore`
 * as a single encoded string, so history survives process restarts and device
 * reboots. Reads are defensive: a missing record, an unreadable file, or a
 * malformed line yields an empty list rather than an exception, so corrupted
 * persisted data cannot crash the application.
 */
class DataStoreConnectionHistoryStore(
    private val dataStore: DataStore<Preferences>,
) : ConnectionHistoryStore {

    override suspend fun load(): List<FailureRecord> {
        val preferences = try {
            dataStore.data.first()
        } catch (error: IOException) {
            // Corrupted or unreadable store: treat as "no history" instead of crashing.
            emptyPreferences()
        }
        return decode(preferences[KEY_FAILURES])
    }

    override suspend fun append(record: FailureRecord): Boolean =
        runCatching {
            dataStore.edit { preferences ->
                val current = decode(preferences[KEY_FAILURES]).toMutableList()
                current += record
                preferences[KEY_FAILURES] = encode(current)
            }
        }.isSuccess

    override suspend fun clear(serverId: String): Boolean =
        runCatching {
            dataStore.edit { preferences ->
                val remaining = decode(preferences[KEY_FAILURES]).filterNot { it.serverId == serverId }
                if (remaining.isEmpty()) {
                    preferences[KEY_FAILURES] = ""
                } else {
                    preferences[KEY_FAILURES] = encode(remaining)
                }
            }
        }.isSuccess

    override suspend fun clear(): Boolean =
        runCatching {
            dataStore.edit { preferences ->
                preferences[KEY_FAILURES] = ""
            }
        }.isSuccess
}

private fun encode(records: List<FailureRecord>): String =
    records.joinToString(RECORD_SEPARATOR) { record ->
        listOf(record.serverId, record.timestampMillis.toString(), record.reason)
            .joinToString(FIELD_SEPARATOR)
    }

private fun decode(raw: String?): List<FailureRecord> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.split(RECORD_SEPARATOR).mapNotNull { line ->
        val parts = line.split(FIELD_SEPARATOR)
        if (parts.size < 3) return@mapNotNull null
        val serverId = parts[0]
        val timestamp = parts[1].toLongOrNull() ?: return@mapNotNull null
        if (serverId.isEmpty()) return@mapNotNull null
        FailureRecord(serverId = serverId, timestampMillis = timestamp, reason = parts[2])
    }
}

/** Convenience factory for production wiring. */
fun Context.connectionHistoryStore(): ConnectionHistoryStore =
    DataStoreConnectionHistoryStore(connectionHistoryDataStore)