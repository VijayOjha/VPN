package com.freevpn.vpn

/**
 * Bounded connection-retry rules for one connect command.
 *
 * A connect command makes at most [MAX_ATTEMPTS] attempts (first try plus
 * retries), never retries the same server, never retries auth/config failures,
 * and is cancelled immediately when the user asks to disconnect. [RETRY_DELAY_MILLIS]
 * pauses between attempts so a failing server is not hammered.
 */
object RetryPolicy {
    /** Total connection attempts per connect command (first try + retries). */
    const val MAX_ATTEMPTS = 3

    /** Pause between attempts. */
    const val RETRY_DELAY_MILLIS = 1_500L

    /**
     * Upper bound for a single attempt.
     *
     * The native core announces progress events but never reports "still
     * connecting", so a silent handshake would hang the service forever without
     * this bound; the attempt is then counted as failed.
     */
    const val CONNECT_TIMEOUT_MILLIS = 30_000L

    /** Whether [failure] permits trying another server. */
    fun isRetryable(failure: ConnectFailure): Boolean = failure.retryable

    /** Whether [failure] should be recorded against the selected server. */
    fun isServerAttributable(failure: ConnectFailure): Boolean = failure.serverAttributable
}