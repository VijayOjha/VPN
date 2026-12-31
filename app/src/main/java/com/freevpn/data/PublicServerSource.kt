package com.freevpn.data

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Supplies the raw text of a published free server list.
 *
 * Kept as an interface so the repository (and its tests) can be driven by a
 * stub instead of the network.
 */
interface PublicServerSource {
    /** Returns the published payload, or throws when it cannot be retrieved. */
    suspend fun fetchRawList(): String
}

/**
 * Fetches VPNGate's published list over HTTPS.
 *
 * Uses [HttpURLConnection] directly: the payload is a single plain-text
 * document, so no additional networking framework is warranted. Timeouts are
 * explicit so a stalled host cannot hang the caller indefinitely.
 */
class VpnGateSource(
    private val url: String = DEFAULT_URL,
    private val connectTimeoutMillis: Int = DEFAULT_CONNECT_TIMEOUT_MILLIS,
    private val readTimeoutMillis: Int = DEFAULT_READ_TIMEOUT_MILLIS,
) : PublicServerSource {

    override suspend fun fetchRawList(): String = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMillis
            readTimeout = readTimeoutMillis
            setRequestProperty("User-Agent", "FreeVPN/$VERSION_NAME")
        }
        try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                throw java.io.IOException("Server list request failed with HTTP $status")
            }
            connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val DEFAULT_URL = "https://www.vpngate.net/api/iphone/"
        const val DEFAULT_CONNECT_TIMEOUT_MILLIS = 15_000
        const val DEFAULT_READ_TIMEOUT_MILLIS = 20_000
        private const val VERSION_NAME = "1.0"
    }
}