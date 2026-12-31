package com.freevpn.data.model

import com.freevpn.R

/**
 * Lifecycle states of a VPN connection.
 *
 * Every state is published by the VPN service: DISCONNECTED, CONNECTING,
 * CONNECTED, DISCONNECTING and ERROR.
 */
enum class ConnectionStatus(val labelResId: Int) {
    DISCONNECTED(R.string.status_disconnected),
    CONNECTING(R.string.status_connecting),
    CONNECTED(R.string.status_connected),
    DISCONNECTING(R.string.status_disconnecting),
    ERROR(R.string.status_error),
}