package com.freevpn.data.reliability

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the failure-to-penalty rules that drive ranking.
 *
 * The contract is deliberately soft: a cooldown only defers a server, penalties
 * decay outside the window, and nothing here can permanently blacklist a server.
 * Timings are injected so the tests stay in milliseconds instead of hours.
 */
class FailurePolicyTest {

    private val policy = FailurePolicy(
        cooldownMillis = 1_000L,
        failureWindowMillis = 5_000L,
        perFailurePenalty = 20,
    )

    private fun record(serverId: String, ageMillis: Long, now: Long = 10_000L) =
        FailureRecord(serverId = serverId, timestampMillis = now - ageMillis, reason = "CONNECT_FAILED")

    @Test
    fun `a server without records is eligible and unpenalised`() {
        val records = emptyList<FailureRecord>()
        assertFalse(policy.isInCooldown("a", records, 10_000L))
        assertTrue(policy.isEligible("a", records, 10_000L))
        assertEquals(0, policy.penalty("a", records, 10_000L))
    }

    @Test
    fun `a recent failure puts the server in cooldown`() {
        val records = listOf(record("a", ageMillis = 200L))
        assertTrue(policy.isInCooldown("a", records, 10_000L))
        assertFalse(policy.isEligible("a", records, 10_000L))
    }

    @Test
    fun `cooldown expiry is strict at exactly the cooldown boundary`() {
        val records = listOf(record("a", ageMillis = 1_000L))
        assertFalse(policy.isInCooldown("a", records, 10_000L))
        assertTrue(policy.isEligible("a", records, 10_000L))
    }

    @Test
    fun `cooldown uses the newest failure only`() {
        val records = listOf(
            record("a", ageMillis = 4_000L),
            record("a", ageMillis = 100L),
            record("a", ageMillis = 900L),
        )
        assertTrue(policy.isInCooldown("a", records, 10_000L))
    }

    @Test
    fun `one recent failure costs one penalty unit`() {
        val records = listOf(record("a", ageMillis = 1_500L))
        assertEquals(20, policy.penalty("a", records, 10_000L))
    }

    @Test
    fun `a server in cooldown is penalised at the blocked penalty`() {
        val records = listOf(record("a", ageMillis = 300L))
        assertEquals(FailurePolicy.BLOCKED_PENALTY, policy.penalty("a", records, 10_000L))
    }

    @Test
    fun `failures inside the window accumulate`() {
        val records = listOf(
            record("a", ageMillis = 1_500L),
            record("a", ageMillis = 2_500L),
            record("a", ageMillis = 4_900L),
        )
        assertEquals(60, policy.penalty("a", records, 10_000L))
    }

    @Test
    fun `failures older than the window are not counted`() {
        val records = listOf(record("a", ageMillis = 5_001L))
        assertEquals(0, policy.penalty("a", records, 10_000L))
    }

    @Test
    fun `the penalty stays below the blocked penalty`() {
        val records = (1..40).map { record("a", ageMillis = 1_100L + 10L * it) }
        val penalty = policy.penalty("a", records, 10_000L)
        assertEquals(FailurePolicy.BLOCKED_PENALTY - 1, penalty)
        assertNotEquals(penalty, FailurePolicy.BLOCKED_PENALTY)
    }

    @Test
    fun `records of other servers do not affect a server`() {
        val records = listOf(
            record("b", ageMillis = 100L),
            record("b", ageMillis = 200L),
            record("b", ageMillis = 300L),
        )
        assertFalse(policy.isInCooldown("a", records, 10_000L))
        assertEquals(0, policy.penalty("a", records, 10_000L))
    }

    @Test
    fun `a blocked server is penalised more than any accumulating server`() {
        val blocked = policy.penalty("a", listOf(record("a", ageMillis = 100L)), 10_000L)
        val accumulating = policy.penalty("b", listOf(record("b", ageMillis = 2_000L)), 10_000L)
        assertTrue(blocked > accumulating)
    }

    @Test
    fun `defaults describe thirty minutes of cooldown and twenty-four hours of window`() {
        assertEquals(30L * 60 * 60 * 1000, FailurePolicy.DEFAULT_COOLDOWN_MILLIS)
        assertEquals(24L * 60 * 60 * 1000, FailurePolicy.DEFAULT_FAILURE_WINDOW_MILLIS)
        assertEquals(20, FailurePolicy.DEFAULT_PER_FAILURE_PENALTY)
        assertEquals(100, FailurePolicy.BLOCKED_PENALTY)
    }
}