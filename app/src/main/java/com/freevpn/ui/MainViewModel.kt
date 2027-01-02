package com.freevpn.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.freevpn.data.ServerFilterCriteria
import com.freevpn.data.ServerQualityEvaluator
import com.freevpn.data.ServerSortOrder
import com.freevpn.data.UnknownCountry
import com.freevpn.data.ServerGrouper
import com.freevpn.data.VpnRepository
import com.freevpn.data.model.ConnectionStatus
import com.freevpn.data.model.ScoredServer
import com.freevpn.data.model.ServerListResult
import com.freevpn.data.model.VpnServer
import com.freevpn.vpn.ConnectionAttempts
import com.freevpn.vpn.FreeVpnService
import com.freevpn.vpn.VpnStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Holds the UI state for the home screen and the server selection screen (MVVM).
 *
 * Nothing is auto-selected: the persisted selection is never applied at startup,
 * so the UI starts with no server until the user explicitly picks one. The
 * published list is loaded once and can be re-fetched on demand, and the
 * selection is reconciled against each fresh list so a stored server that is no
 * longer published is flagged rather than silently replaced.
 *
 * VPN connection orchestration starts and stops the OpenVPN 3 VPN service and
 * mirrors its published state into [uiState]; the VPN permission flow itself
 * lives in the fragment, which owns the consent launcher.
 */
class MainViewModel(
    private val repository: VpnRepository = VpnRepository(),
    private val appContext: Context? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        MainUiState(
            connectionStatus = ConnectionStatus.DISCONNECTED,
            selectedServer = repository.currentServer(),
            serverListStatus = ServerListStatus.LOADING,
        )
    )

    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    /** True while a list fetch is in flight. The status enum alone cannot guard
     *  this: the initial state is already LOADING, which would make the first
     *  load look like a duplicate and skip it forever. */
    private var loadInProgress = false

    init {
        viewModelScope.launch {
            // Mirror the service's published state into the UI state so the
            // home screen always reflects the real tunnel lifecycle. One
            // collector for the ViewModel's lifetime; teardown cancels it.
            VpnStatus.registry.status.collect { status ->
                _uiState.update { it.copy(connectionStatus = status) }
            }
            // Mirror the service's retry bookkeeping: how many attempts this
            // command started and the reason of the latest failed one, so the UI
            // can report retries without owning connection state or the engine.
            ConnectionAttempts.registry.info.collect { info ->
                _uiState.update {
                    it.copy(
                        connectionAttempts = info.attempts,
                        lastFailureReason = info.lastFailureReason,
                    )
                }
            }
        }
        // Nothing is auto-selected: the persisted selection is never applied at
        // startup, so the UI starts with no server until the user explicitly
        // picks one. The list is fetched once here; the selection screen
        // re-fetches on every open.
        loadServers(isRefresh = false)
    }

    /**
     * Loads the published server list.
     *
     * @param isRefresh true when the user explicitly asked for a re-fetch,
     *   so the UI can show a refresh indicator instead of the full loading state.
     */
    fun loadServers(isRefresh: Boolean) {
        // Ignore a second request while one is already in flight.
        if (loadInProgress) return
        loadInProgress = true

        viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(serverListStatus = ServerListStatus.LOADING, isRefreshing = isRefresh, serverListError = null)
                }
                when (val result = repository.refreshServers()) {
                    is ServerListResult.Success -> {
                        // Re-match the selection against the fresh list; a stored
                        // server that is no longer published is flagged, never replaced.
                        runCatching { repository.reconcileSelection(result.servers) }
                        _uiState.update {
                            // Only real published countries are offered as filter
                            // choices; the no-known-country case stays out of the
                            // spinner (those servers remain in the list, pinned
                            // last by the grouper).
                            val countries = result.servers.map { it.country }
                                .filterNot { UnknownCountry.isUnknown(it) }
                                .distinct()
                                .sortedWith(String.CASE_INSENSITIVE_ORDER)
                            // A country filter that is no longer published falls back to "any country".
                            val filter = normalizeCountryFilter(it.serverFilter, countries)
                            it.copy(
                                serverListStatus = ServerListStatus.LOADED,
                                servers = result.servers,
                                displayedServers = present(result.servers, filter, it.sortOrder),
                                countryOptions = countries,
                                hasUptimeData = result.servers.any { srv -> srv.uptimeMillis != null },
                                serverFilter = filter,
                                selectedServer = repository.currentServer(),
                                selectedServerUnavailable = selectionUnavailable(),
                                isRefreshing = false,
                            )
                        }
                    }
                    ServerListResult.Empty -> _uiState.update {
                        it.copy(
                            serverListStatus = ServerListStatus.EMPTY,
                            servers = emptyList(),
                            displayedServers = emptyList(),
                            countryOptions = emptyList(),
                            hasUptimeData = false,
                            isRefreshing = false,
                        )
                    }
                    is ServerListResult.Failure -> _uiState.update {
                        it.copy(serverListStatus = ServerListStatus.ERROR, serverListError = result.message, isRefreshing = false)
                    }
                }
            } finally {
                loadInProgress = false
            }
        }
    }

    /** Records the server the user picked, persists its identity, and returns it to the UI state. */
    fun selectServer(server: VpnServer) {
        repository.selectServer(server)
        _uiState.update { it.copy(selectedServer = server, selectedServerUnavailable = false) }
        viewModelScope.launch {
            runCatching { repository.persistSelection(server) }
        }
    }

    /** Explicitly removes the user's selection from memory and from persistence. */
    fun clearSelection() {
        viewModelScope.launch {
            runCatching { repository.clearSelection() }
            _uiState.update { it.copy(selectedServer = null, selectedServerUnavailable = false) }
        }
    }

    /** True when a selection exists but the loaded list does not contain it. */
    private fun selectionUnavailable(): Boolean =
        repository.currentServer() != null && !repository.isSelectionPublished()

    // --- Sorting and filtering (operate on the loaded collection; never re-fetch) ---

    /** Re-orders the displayed collection; the loaded list itself is untouched. */
    fun setSortOrder(order: ServerSortOrder) {
        if (_uiState.value.sortOrder == order) return
        _uiState.update {
            it.copy(sortOrder = order, displayedServers = present(it.servers, it.serverFilter, order))
        }
    }

    /** Keeps only servers from the given published country; null means any country. */
    fun setCountryFilter(country: String?) {
        if (_uiState.value.serverFilter.country == country) return
        updateFilter { it.copy(country = country) }
    }

    /** Keeps only servers whose name or country contains the search query;
     *  blank input clears the search. Reuses the existing criteria pipeline. */
    fun setSearchQuery(query: String?) {
        val normalized = query?.trim()?.ifEmpty { null }
        if (_uiState.value.serverFilter.query == normalized) return
        updateFilter { it.copy(query = normalized) }
    }

    /** Keeps only servers with published ping information. */
    fun setRequirePublishedPing(enabled: Boolean) {
        if (_uiState.value.serverFilter.requirePublishedPing == enabled) return
        updateFilter { it.copy(requirePublishedPing = enabled) }
    }

    /** Keeps only servers with published speed information. */
    fun setRequirePublishedSpeed(enabled: Boolean) {
        if (_uiState.value.serverFilter.requirePublishedSpeed == enabled) return
        updateFilter { it.copy(requirePublishedSpeed = enabled) }
    }

    /** Applies a minimum published-uptime threshold; null removes the threshold. */
    fun setMinUptimeMillis(millis: Long?) {
        if (_uiState.value.serverFilter.minUptimeMillis == millis) return
        updateFilter { it.copy(minUptimeMillis = millis) }
    }

    /** Drops every filter condition and restores the full published collection. */
    fun clearServerFilters() {
        updateFilter { ServerFilterCriteria() }
    }

    private fun updateFilter(transform: (ServerFilterCriteria) -> ServerFilterCriteria) {
        _uiState.update {
            val filter = transform(it.serverFilter)
            it.copy(serverFilter = filter, displayedServers = present(it.servers, filter, it.sortOrder))
        }
    }

    private fun normalizeCountryFilter(
        filter: ServerFilterCriteria,
        countries: List<String>,
    ): ServerFilterCriteria {
        if (filter.country != null && countries.none { it.equals(filter.country, ignoreCase = true) }) {
            return filter.copy(country = null)
        }
        return filter
    }

    /**
     * Builds the displayed collection from the already-loaded list: filter,
     * score each server once, then sort. No network access happens here and
     * the repository collection is never mutated. The work is bounded (the
     * published list holds roughly 100 servers), so running it on the main
     * thread does not block the UI meaningfully.
     */
    private fun present(
        servers: List<VpnServer>,
        filter: ServerFilterCriteria,
        order: ServerSortOrder,
    ): List<ScoredServer> {
        val filtered = servers.filter(filter::matches)
        val scored = filtered.map { ScoredServer(it, ServerQualityEvaluator.score(it)) }
        return ServerGrouper.group(scored, order)
    }

    /** The connection state as published by the VPN service. */
    fun connectionStatus(): ConnectionStatus = VpnStatus.registry.current()

    /**
     * Starts the OpenVPN 3 service.
     *
     * The caller is responsible for the VPN permission flow; this only starts
     * the service once permission is granted. Duplicate taps are ignored while
     * a connection attempt or session is already in flight. The selected
     * server's published profile travels with the start, decoded and validated
     * inside the service before the engine is touched.
     */
    fun startVpnService() {
        val context = appContext ?: return
        val status = VpnStatus.registry.current()
        if (status == ConnectionStatus.CONNECTING ||
            status == ConnectionStatus.CONNECTED ||
            status == ConnectionStatus.DISCONNECTING
        ) return
        val server = repository.currentServer()
        FreeVpnService.connect(context, server?.id, server?.displayName, server?.country, server?.openvpnConfigBase64)
    }

    /** Asks the running session to close; a no-op while already disconnected. */
    fun requestDisconnect() {
        val context = appContext ?: return
        if (VpnStatus.registry.current() == ConnectionStatus.DISCONNECTED) return
        FreeVpnService.disconnect(context)
    }
}