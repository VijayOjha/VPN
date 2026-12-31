package com.freevpn.data.reliability

/**
 * Turns recorded failures into a ranking penalty and an eligibility gate.
 *
 * Framing, mirroring [com.freevpn.data.ServerQualityEvaluator]: this is an
 * estimate built from local observation, not a connectivity test. A server is
 * never permanently blacklisted — a cooldown only defers it, and a successful
 * connection clears its records entirely.
 *
 * All timings are injected so tests can use milliseconds instead of hours.
 */
class FailurePolicy(
    private val cooldownMillis: Long = DEFAULT_COOLDOWN_MILLIS,
    private val failureWindowMillis: Long = DEFAULT_FAILURE_WINDOW_MILLIS,
    private val perFailurePenalty: Int = DEFAULT_PER_FAILURE_PENALTY,
) {
    /**
     * True while the most recent failure for [serverId] is still inside the
     * cooldown window. Expiry is strict: once `now - latest >= cooldownMillis`
     * the server is eligible again.
     */
    fun isInCooldown(serverId: String, records: List<FailureRecord>, nowMillis: Long): Boolean {
        val latest = latestFailureMillis(serverId, records) ?: return false
        return nowMillis - latest < cooldownMillis
    }

    /**
     * Ranking penalty for [serverId]: [BLOCKED_PENALTY] while in cooldown,
     * otherwise the count of failures inside [failureWindowMillis] scaled by
     * [perFailurePenalty], capped below the blocked penalty. Servers with no
     * recorded failure score zero.
     */
    fun penalty(serverId: String, records: List<FailureRecord>, nowMillis: Long): Int {
        val serverFailures = records.filter { it.serverId == serverId }
        if (serverFailures.isEmpty()) return 0
        val latest = serverFailures.maxOf { it.timestampMillis }
        if (nowMillis - latest < cooldownMillis) return BLOCKED_PENALTY
        val recentCount = serverFailures.count { nowMillis - it.timestampMillis <= failureWindowMillis }
        return (recentCount * perFailurePenalty).coerceIn(0, BLOCKED_PENALTY - 1)
    }

    /** A server is eligible to be selected when it is outside its cooldown. */
    fun isEligible(serverId: String, records: List<FailureRecord>, nowMillis: Long): Boolean =
        !isInCooldown(serverId, records, nowMillis)

    private fun latestFailureMillis(serverId: String, records: List<FailureRecord>): Long? =
        records.filter { it.serverId == serverId }.maxOfOrNull { it.timestampMillis }

    companion object {
        /** 30 minutes: how long a failed server is deferred before it is retryable. */
        const val DEFAULT_COOLDOWN_MILLIS = 30L * 60 * 60 * 1000
        /** 24 hours: window over which failures accumulate into a penalty. */
        const val DEFAULT_FAILURE_WINDOW_MILLIS = 24L * 60 * 60 * 1000
        /** Ranking penalty added per failure inside the window. */
        const val DEFAULT_PER_FAILURE_PENALTY = 20
        /** Penalty applied while a server is in cooldown; never used as a permanent ban. */
        const val BLOCKED_PENALTY = 100
    }
}