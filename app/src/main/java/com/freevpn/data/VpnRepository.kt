package com.freevpn.data

import com.freevpn.data.model.ServerListResult
import com.freevpn.data.model.VpnServer
import com.freevpn.data.persistence.ServerSelection
import com.freevpn.data.persistence.SelectedServerStore
import com.freevpn.data.reliability.ConnectionHistoryStore
import com.freevpn.data.reliability.FailurePolicy
import com.freevpn.data.reliability.FailureRecord
import com.freevpn.data.reliability.ServerRanker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Data layer entry point for VPN data.
 *
 * Responsibilities at this stage:
 *  - fetch, parse and validate a publicly published server list,
 *  - hold the user's server selection and persist its identity (address,
 *    hostname, country) so the selection survives app restarts.
 *
 * All network and parsing work runs off the main thread. The selected server's
 * identity and its published Base64 profile are persisted; the published list
 * itself is re-fetched on demand and never stored. When the persisted identity
 * cannot be matched against the freshly fetched list, the selection is marked
 * unavailable instead of being silently replaced by some other server.
 *
 * The published list comes from [source] plus any [extraSources]; each is fetched
 * independently so one failing source is isolated, and duplicate ids are merged
 * once. With no extra sources the behaviour matches a single published list.
 *
 * @param selectionStore persistence for the selected identity; when null the
 *   selection stays in memory only (used by tests and flows that opt out).
 * @param historyStore persistence of failures observed on this device; when null
 *   nothing is recorded and ranking falls back to published quality alone.
 */
class VpnRepository(
    private val source: PublicServerSource = VpnGateSource(),
    private val extraSources: List<PublicServerSource> = emptyList(),
    private val parser: VpnServerParser = VpnServerParser,
    private val selectionStore: SelectedServerStore? = null,
    private val historyStore: ConnectionHistoryStore? = null,
) {
    private var selectedServer: VpnServer? = null
    /** Last successfully parsed published list; retry candidates are ranked from it. */
    private var publishedServers: List<VpnServer> = emptyList()
    /** False once the loaded published list proves the selection is no longer published. */
    private var selectionPublished: Boolean = true
    /** Last identity record written to the store; used to skip duplicate writes. */
    private var lastPersistedSelection: ServerSelection? = null

    /** The server currently selected by the user, or null when none is chosen. */
    fun currentServer(): VpnServer? = selectedServer

    /** Whether the current selection is still present in the loaded published list. */
    fun isSelectionPublished(): Boolean = selectionPublished

    /** Records the user's selection so the home screen can render it. */
    fun selectServer(server: VpnServer) {
        selectedServer = server
        selectionPublished = true
    }

    /**
     * Restores the persisted selection at startup.
     *
     * The stored identity (address, hostname, country) and the published
     * Base64 profile are restored; published metrics (ping, speed, sessions,
     * uptime) are not stored, so a restored entry carries none of those. The
     * restored selection is marked published until the first list refresh
     * proves otherwise. A missing or corrupt record yields null and never
     * crashes.
     */
    suspend fun restoreSelection(): VpnServer? {
        val store = selectionStore ?: return null
        val selection = runCatching { store.load() }.getOrNull() ?: return null
        val server = VpnServer(
            id = selection.ipAddress,
            displayName = selection.hostName?.takeIf { it.isNotBlank() } ?: selection.ipAddress,
            country = selection.country?.takeIf { it.isNotBlank() } ?: "Unknown",
            countryCode = selection.countryCode,
            ipAddress = selection.ipAddress,
            openvpnConfigBase64 = selection.openvpnConfigBase64,
        )
        selectedServer = server
        selectionPublished = true
        lastPersistedSelection = selection
        return server
    }

    /** Persists the selection's identity; skips writes when nothing changed. */
    suspend fun persistSelection(server: VpnServer) {
        val store = selectionStore ?: return
        val selection = server.toSelection()
        if (selection == lastPersistedSelection) return
        val saved = runCatching { store.save(selection) }.isSuccess
        if (saved) lastPersistedSelection = selection
    }

    /** Drops the in-memory selection and clears the persisted record. */
    suspend fun clearSelection() {
        selectedServer = null
        selectionPublished = true
        lastPersistedSelection = null
        runCatching { selectionStore?.clear() }
    }

    /**
     * Reconciles the current selection against a freshly loaded published list.
     *
     * Matching prefers the stable address (id), then the hostname, so a server
     * whose metrics changed keeps its selection. When no published server
     * matches, the selection's identity is preserved and flagged as no longer
     * published; some other server is never auto-substituted.
     */
    suspend fun reconcileSelection(servers: List<VpnServer>) {
        val current = selectedServer ?: return
        val match = servers.firstOrNull { server ->
            server.id == current.id ||
                (current.ipAddress != null && server.ipAddress == current.ipAddress) ||
                (current.displayName.isNotBlank() && server.displayName == current.displayName)
        }
        if (match != null) {
            selectedServer = match
            selectionPublished = true
            persistSelection(match)
        } else {
            selectionPublished = false
        }
    }

    /**
     * Fetches and validates the published list from [source] plus [extraSources].
     *
     * Each source is fetched independently, so one failing source is isolated and
     * the others still contribute; duplicate ids are merged once. An empty
     * published list is reported as [ServerListResult.Empty] rather than as a
     * failure, so the UI can distinguish "nothing published" from "the request
     * failed".
     */
    suspend fun refreshServers(): ServerListResult = withContext(Dispatchers.IO) {
        val sources = listOf(source) + extraSources
        val servers = mutableListOf<VpnServer>()
        var anySucceeded = false
        var lastError: Exception? = null

        for (candidate in sources) {
            try {
                servers += parser.parse(candidate.fetchRawList())
                anySucceeded = true
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                lastError = error
            }
        }

        if (!anySucceeded) {
            return@withContext ServerListResult.Failure(
                lastError?.message?.takeIf { it.isNotBlank() } ?: "Could not load the server list"
            )
        }

        // A single source keeps its own parse order; several sources are merged
        // and de-duplicated by id so a repeated entry is not selected twice.
        val merged = if (sources.size == 1) servers else servers.distinctBy { it.id }
        publishedServers = merged
        if (merged.isEmpty()) ServerListResult.Empty else ServerListResult.Success(merged)
    }

    /**
     * Appends one failure observed on this device for [serverId].
     *
     * Nothing is stored when no history store was supplied or the id is blank,
     * and a storage failure never propagates: bookkeeping must never be able to
     * break the connection command that produced it.
     */
    suspend fun recordFailure(serverId: String?, reason: String) {
        val store = historyStore ?: return
        if (serverId.isNullOrBlank()) return
        runCatching {
            store.append(
                FailureRecord(
                    serverId = serverId,
                    timestampMillis = System.currentTimeMillis(),
                    reason = reason,
                )
            )
        }
    }

    /**
     * Clears [serverId]'s records: a server that connected successfully is trusted
     * again, and never carries a permanent penalty.
     */
    suspend fun recordSuccess(serverId: String?) {
        val store = historyStore ?: return
        if (serverId.isNullOrBlank()) return
        runCatching { store.clear(serverId) }
    }

    /**
     * Published servers ordered by reliability first, then by published quality.
     *
     * Reliability comes only from this device's own observations: servers inside
     * their cooldown sort below eligible ones, then ascending failure penalty,
     * then published uptime, ping, speed and name. This is an estimate, never a
     * connectivity test, and a cooldown defers a server rather than banning it.
     *
     * [excludeIds] are dropped so the caller can walk down the list while retrying.
     * Candidates come from the last successful list; a failed refresh leaves the
     * previous list in place instead of clearing it.
     */
    suspend fun rankedCandidates(excludeIds: Set<String> = emptySet()): List<VpnServer> =
        withContext(Dispatchers.IO) {
            val records = runCatching { historyStore?.load() }.getOrNull() ?: emptyList()
            val pool = publishedServers.filterNot { it.id in excludeIds }
            ServerRanker.rank(pool, records, System.currentTimeMillis(), FailurePolicy())
        }

    /** Projection of a server matching what the store persists (identity + profile). */
    private fun VpnServer.toSelection(): ServerSelection = ServerSelection(
        ipAddress = ipAddress ?: id,
        hostName = displayName.takeIf { it.isNotBlank() },
        country = country.takeIf { it.isNotBlank() },
        countryCode = countryCode,
        openvpnConfigBase64 = openvpnConfigBase64,
    )
}