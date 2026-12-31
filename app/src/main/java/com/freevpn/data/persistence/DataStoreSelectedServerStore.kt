package com.freevpn.data.persistence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.io.IOException

private val Context.selectedServerDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "selected_server",
)

private val KEY_IP_ADDRESS = stringPreferencesKey("selected_ip_address")
private val KEY_HOST_NAME = stringPreferencesKey("selected_host_name")
private val KEY_COUNTRY = stringPreferencesKey("selected_country")
private val KEY_COUNTRY_CODE = stringPreferencesKey("selected_country_code")
private val KEY_CONFIG_BASE64 = stringPreferencesKey("selected_config_base64")

/**
 * DataStore Preferences backed implementation of [SelectedServerStore].
 *
 * The record lives in the app-private file `datastore/selected_server.preferences_datastore`,
 * so the selection survives process restarts and device reboots. Reads are
 * defensive: a missing record, an unreadable file, or a blank value yields
 * null rather than an exception, so corrupted persisted data cannot crash the
 * application.
 */
class DataStoreSelectedServerStore(
    private val dataStore: DataStore<Preferences>,
) : SelectedServerStore {

    override suspend fun save(selection: ServerSelection) {
        dataStore.edit { preferences ->
            preferences[KEY_IP_ADDRESS] = selection.ipAddress
            selection.hostName?.let { preferences[KEY_HOST_NAME] = it }
            selection.country?.let { preferences[KEY_COUNTRY] = it }
            selection.countryCode?.let { preferences[KEY_COUNTRY_CODE] = it }
            selection.openvpnConfigBase64?.let { preferences[KEY_CONFIG_BASE64] = it }
        }
    }

    override suspend fun clear() {
        dataStore.edit { preferences ->
            preferences.clear()
        }
    }

    override suspend fun load(): ServerSelection? {
        val preferences = try {
            dataStore.data.first()
        } catch (error: IOException) {
            // Corrupted or unreadable store: treat as "no selection" instead of crashing.
            emptyPreferences()
        }

        val ipAddress = preferences[KEY_IP_ADDRESS]?.trim().orEmpty()
        if (ipAddress.isEmpty()) {
            return null
        }

        return ServerSelection(
            ipAddress = ipAddress,
            hostName = preferences[KEY_HOST_NAME]?.trim()?.takeIf { it.isNotEmpty() },
            country = preferences[KEY_COUNTRY]?.trim()?.takeIf { it.isNotEmpty() },
            countryCode = preferences[KEY_COUNTRY_CODE]?.trim()?.takeIf { it.isNotEmpty() },
            openvpnConfigBase64 = preferences[KEY_CONFIG_BASE64]?.trim()?.takeIf { it.isNotEmpty() },
        )
    }
}

/** Convenience factory for production wiring. */
fun Context.selectedServerStore(): SelectedServerStore =
    DataStoreSelectedServerStore(selectedServerDataStore)