package com.freevpn.data.reliability

import com.freevpn.data.model.VpnServer

/**
 * Ranks servers by reliability before connectivity quality.
 *
 * Order: (1) servers currently in cooldown are deprioritised below eligible
 * ones, (2) by ascending failure penalty, (3) uptime descending, (4) ping
 * ascending, (5) advertised speed descending, (6) display name ascending.
 * Null metadata sorts last within its tier, mirroring [ServerSorter] so the
 * result is stable and the input list is never mutated. Advertised speed is a
 * publisher figure, never a measured throughput.
 */
object ServerRanker {
    fun rank(
        servers: List<VpnServer>,
        failureRecords: List<FailureRecord> = emptyList(),
        nowMillis: Long = System.currentTimeMillis(),
        policy: FailurePolicy = FailurePolicy(),
    ): List<VpnServer> = servers.sortedWith(comparator(failureRecords, nowMillis, policy))

    private fun comparator(
        records: List<FailureRecord>,
        nowMillis: Long,
        policy: FailurePolicy,
    ): Comparator<VpnServer> = Comparator { left, right ->
        compare(left, right, records, nowMillis, policy)
    }

    /** The full ordering of two servers: every rule only breaks a tie left by the one above it. */
    private fun compare(
        left: VpnServer,
        right: VpnServer,
        records: List<FailureRecord>,
        nowMillis: Long,
        policy: FailurePolicy,
    ): Int {
        val leftBlocked = policy.isInCooldown(left.id, records, nowMillis)
        val rightBlocked = policy.isInCooldown(right.id, records, nowMillis)
        if (leftBlocked != rightBlocked) return if (leftBlocked) 1 else -1

        val leftPenalty = policy.penalty(left.id, records, nowMillis)
        val rightPenalty = policy.penalty(right.id, records, nowMillis)
        if (leftPenalty != rightPenalty) return leftPenalty.compareTo(rightPenalty)

        val byUptime = compareDesc(left.uptimeMillis, right.uptimeMillis)
        if (byUptime != 0) return byUptime
        val byPing = compareAsc(left.pingMillis, right.pingMillis)
        if (byPing != 0) return byPing
        val bySpeed = compareDesc(left.speedMbps, right.speedMbps)
        if (bySpeed != 0) return bySpeed
        return NAME_ORDER.compare(left.displayName, right.displayName)
    }

    /** Case-insensitive display-name order, so ranking does not depend on case. */
    private val NAME_ORDER = Comparator<String> { a, b -> a.compareTo(b, ignoreCase = true) }

    private fun <T : Comparable<T>> compareAsc(a: T?, b: T?): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        else -> a.compareTo(b)
    }

    private fun <T : Comparable<T>> compareDesc(a: T?, b: T?): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        else -> b.compareTo(a)
    }
}