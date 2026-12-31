package com.freevpn.ui

import com.freevpn.data.ServerFilterCriteria
import com.freevpn.data.ServerSortOrder
import com.freevpn.data.model.ConnectionStatus
import com.freevpn.data.model.ScoredServer
import com.freevpn.data.model.VpnServer

/**
 * Immutable snapshot of everything the home screen needs to render.
 *
 * The server-list fields drive the selection screen; the connection fields
 * are extended with progress and error detail once VPN connectivity is
 * implemented.
 *
 * [servers] is the full published collection exactly as loaded; [displayedServers]
 * is that collection after filtering and sorting, with each server's quality
 * estimate precomputed once so rows never recalculate it while binding.
 * [sortOrder] and [serverFilter] record the user's choices so the controls can
 * be re-synced after configuration changes.
 */
data class MainUiState(
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val selectedServer: VpnServer? = null,
    /** True when a restored selection is no longer present in the published list. */
    val selectedServerUnavailable: Boolean = false,
    val serverListStatus: ServerListStatus = ServerListStatus.IDLE,
    val servers: List<VpnServer> = emptyList(),
    val displayedServers: List<ScoredServer> = emptyList(),
    val countryOptions: List<String> = emptyList(),
    val hasUptimeData: Boolean = false,
    val sortOrder: ServerSortOrder = ServerSortOrder.RECOMMENDED,
    val serverFilter: ServerFilterCriteria = ServerFilterCriteria(),
    val isRefreshing: Boolean = false,
    val serverListError: String? = null,

    /** Attempts made for the current connect command; 0 when none was started. */
    val connectionAttempts: Int = 0,

    /**
     * Reason of the most recent failed attempt, null while attempts are healthy.
     *
     * Lets the UI report that a server was retried elsewhere without the view
     * model ever owning connection state or the engine.
     */
    val lastFailureReason: String? = null,
)