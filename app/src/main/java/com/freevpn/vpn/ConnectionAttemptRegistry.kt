package com.freevpn.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Immutable bookkeeping of one connect command.
 *
 * [attempts] counts the attempts started for that command; [lastFailureReason]
 * explains the most recent failed attempt and is null while attempts are healthy.
 */
data class ConnectionAttemptInfo(
    val attempts: Int = 0,
    val lastFailureReason: String? = null,
)

/**
 * Process-wide retry bookkeeping, shared by [FreeVpnService] and the view models.
 *
 * The service is the only writer: it publishes when an attempt starts and when
 * one fails, so the UI can report bounded retries without owning connection
 * state. Like [VpnStatus] it holds nothing beyond this snapshot.
 */
class ConnectionAttemptRegistry {
    private val _info = MutableStateFlow(ConnectionAttemptInfo())

    /** Current bookkeeping; never null. */
    val info: StateFlow<ConnectionAttemptInfo> = _info.asStateFlow()

    /** Records [attempts] started and the reason of the latest failed attempt. */
    fun publish(attempts: Int, lastFailureReason: String?) {
        _info.value = ConnectionAttemptInfo(attempts, lastFailureReason)
    }

    /** Clears bookkeeping so a later command is not judged by an earlier one. */
    fun reset() {
        _info.value = ConnectionAttemptInfo()
    }
}

/** Singleton registry used across the app. */
object ConnectionAttempts {
    val registry: ConnectionAttemptRegistry = ConnectionAttemptRegistry()
}