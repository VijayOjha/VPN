package com.freevpn.vpn

/**
 * Pure, testable bookkeeping for one connect command's retry loop.
 *
 * Enforces the [RetryPolicy] bounds without touching Android APIs: at most
 * [RetryPolicy.MAX_ATTEMPTS] attempts, a server is never retried, and once the
 * user requests a disconnect no further attempt is ever allowed. It is safe to
 * reuse across attempts and to reset between connect commands.
 */
class RetryController {
    private var attemptsMade = 0
    private val triedServerIds = mutableSetOf<String>()
    private var userDisconnectRequested = false

    /** Number of attempts started so far. */
    val attempts: Int get() = attemptsMade

    /** Snapshot of servers already tried this command, for exclusion in ranking. */
    fun triedServerIds(): Set<String> = triedServerIds.toSet()

    /**
     * True when another attempt may start: under the attempt limit, not cancelled
     * by the user, and the candidate server has not already been tried.
     */
    fun canAttempt(serverId: String?): Boolean {
        if (userDisconnectRequested) return false
        if (attemptsMade >= RetryPolicy.MAX_ATTEMPTS) return false
        if (serverId == null || serverId in triedServerIds) return false
        return true
    }

    /** Records that an attempt for [serverId] is starting. */
    fun markAttempt(serverId: String?) {
        attemptsMade++
        if (serverId != null) triedServerIds += serverId
    }

    /** The user asked to disconnect: no further attempts, ever. */
    fun requestUserDisconnect() { userDisconnectRequested = true }

    fun isUserDisconnectRequested(): Boolean = userDisconnectRequested

    /** Clears all state for a fresh connect command. */
    fun reset() {
        attemptsMade = 0
        triedServerIds.clear()
        userDisconnectRequested = false
    }
}