package com.freevpn.vpn

import com.freevpn.data.model.ConnectionStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe holder of the VPN connection state.
 *
 * The service publishes states here; the UI observes them. Keeping this a plain
 * object (no Android classes) makes the state machine unit-testable and lets the
 * service and the view model share exactly one instance without binding or leaks.
 *
 * Guards:
 *  - [tryBeginConnecting] only succeeds from DISCONNECTED or ERROR, so a
 *    duplicate connect tap can never start a second attempt or a second tunnel.
 *  - [tryBeginDisconnecting] only succeeds from an active state, so a duplicate
 *    disconnect is ignored instead of re-entering cleanup.
 */
class VpnStatusRegistry {
    private val _status = MutableStateFlow(ConnectionStatus.DISCONNECTED)

    /** Observable connection state, observed by the UI view models. */
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    /** The current state as published so far. */
    fun current(): ConnectionStatus = _status.value

    /** Publishes a state unconditionally; used by the service after real events. */
    fun publish(status: ConnectionStatus) {
        _status.value = status
    }

    /**
     * Claims the right to start a connection attempt.
     *
     * @return true when the transition DISCONNECTED/ERROR -> CONNECTING was made;
     *   false when a connection or disconnect is already in flight (duplicate guard).
     */
    fun tryBeginConnecting(): Boolean = synchronized(this) {
        val current = current()
        if (current == ConnectionStatus.DISCONNECTED || current == ConnectionStatus.ERROR) {
            publish(ConnectionStatus.CONNECTING)
            true
        } else {
            false
        }
    }

    /**
     * Claims the right to tear down the tunnel.
     *
     * @return true when the transition to DISCONNECTING was made; false when the
     *   connection is already disconnected or already disconnecting (duplicate guard).
     */
    fun tryBeginDisconnecting(): Boolean = synchronized(this) {
        val current = current()
        if (current == ConnectionStatus.CONNECTING ||
            current == ConnectionStatus.CONNECTED ||
            current == ConnectionStatus.ERROR
        ) {
            publish(ConnectionStatus.DISCONNECTING)
            true
        } else {
            false
        }
    }
}

/**
 * Process-wide registry shared by [FreeVpnService] and the UI view models, so
 * both sides always agree on the connection state.
 */
object VpnStatus {
    val registry: VpnStatusRegistry = VpnStatusRegistry()
}