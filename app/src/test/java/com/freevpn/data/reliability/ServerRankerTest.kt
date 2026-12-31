package com.freevpn.data.reliability

import com.freevpn.data.model.VpnServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the ranking order.
 *
 * Order: cooldown-blocked last, then ascending failure penalty, then published
 * uptime (descending), published ping (ascending), published speed
 * (descending), then display name case-insensitively ascending. Missing
 * published metadata sorts last inside its own tier, and the input list is
 * never reordered in place.
 */
class ServerRankerTest {

    private val policy = FailurePolicy(
        cooldownMillis = 1_000L,
        failureWindowMillis = 5_000L,
        perFailurePenalty = 20,
    )

    private fun server(
        id: String,
        displayName: String = id,
        uptimeMillis: Long? = null,
        pingMillis: Int? = null,
        speedMbps: Double? = null,
    ) = VpnServer(
        id = id,
        displayName = displayName,
        country = "X",
        uptimeMillis = uptimeMillis,
        pingMillis = pingMillis,
        speedMbps = speedMbps,
    )

    @Test
    fun `an empty list ranks to an empty list`() {
        assertTrue(ServerRanker.rank(emptyList(), emptyList(), 0L, policy).isEmpty())
    }

    @Test
    fun `a server in cooldown is ranked last`() {
        val ranked = ServerRanker.rank(
            servers = listOf(server("clean"), server("blocked")),
            failureRecords = listOf(FailureRecord("blocked", 9_900L, "CONNECT_FAILED")),
            nowMillis = 10_000L,
            policy = policy,
        )
        assertEquals(listOf("clean", "blocked"), ranked.map { it.id })
    }

    @Test
    fun `fewer recorded failures rank ahead of more`() {
        val records = listOf(
            FailureRecord("few", 9_000L, "CONNECT_FAILED"),
            FailureRecord("many", 8_500L, "CONNECT_FAILED"),
            FailureRecord("many", 7_500L, "CONNECT_FAILED"),
        )
        val ranked = ServerRanker.rank(
            servers = listOf(server("many"), server("few"), server("never")),
            failureRecords = records,
            nowMillis = 10_000L,
            policy = policy,
        )
        assertEquals(listOf("never", "few", "many"), ranked.map { it.id })
    }

    @Test
    fun `equal penalties fall back to published uptime, highest first`() {
        val ranked = ServerRanker.rank(
            servers = listOf(server("low", uptimeMillis = 1_000L), server("high", uptimeMillis = 9_000L)),
            failureRecords = emptyList(),
            nowMillis = 10_000L,
            policy = policy,
        )
        assertEquals(listOf("high", "low"), ranked.map { it.id })
    }

    @Test
    fun `equal uptime falls back to published ping, lowest first`() {
        val ranked = ServerRanker.rank(
            servers = listOf(server("slowPing", pingMillis = 300), server("fastPing", pingMillis = 20)),
            failureRecords = emptyList(),
            nowMillis = 10_000L,
            policy = policy,
        )
        assertEquals(listOf("fastPing", "slowPing"), ranked.map { it.id })
    }

    @Test
    fun `equal ping falls back to published speed, highest first`() {
        val ranked = ServerRanker.rank(
            servers = listOf(server("slow", speedMbps = 1.0), server("fast", speedMbps = 900.0)),
            failureRecords = emptyList(),
            nowMillis = 10_000L,
            policy = policy,
        )
        assertEquals(listOf("fast", "slow"), ranked.map { it.id })
    }

    @Test
    fun `display name breaks a full tie, case-insensitively`() {
        val ranked = ServerRanker.rank(
            servers = listOf(server("z", displayName = "zeta"), server("a", displayName = "Alpha")),
            failureRecords = emptyList(),
            nowMillis = 10_000L,
            policy = policy,
        )
        assertEquals(listOf("a", "z"), ranked.map { it.id })
    }

    @Test
    fun `missing published metadata sorts last inside its tier`() {
        val ranked = ServerRanker.rank(
            servers = listOf(
                server("noUptime"),
                server("hasUptime", uptimeMillis = 1L),
                server("betterUptime", uptimeMillis = 2L),
            ),
            failureRecords = emptyList(),
            nowMillis = 10_000L,
            policy = policy,
        )
        assertEquals(listOf("betterUptime", "hasUptime", "noUptime"), ranked.map { it.id })
    }

    @Test
    fun `missing ping and speed also sort last inside their tiers`() {
        val ranked = ServerRanker.rank(
            servers = listOf(server("noPing"), server("slowPing", pingMillis = 500)),
            failureRecords = emptyList(),
            nowMillis = 10_000L,
            policy = policy,
        )
        assertEquals(listOf("slowPing", "noPing"), ranked.map { it.id })

        val bySpeed = ServerRanker.rank(
            servers = listOf(server("noSpeed"), server("slowSpeed", speedMbps = 1.0)),
            failureRecords = emptyList(),
            nowMillis = 10_000L,
            policy = policy,
        )
        assertEquals(listOf("slowSpeed", "noSpeed"), bySpeed.map { it.id })
    }

    @Test
    fun `the input list is not reordered in place`() {
        val servers = listOf(server("blocked"), server("clean"))
        val original = servers.toList()
        ServerRanker.rank(
            servers = servers,
            failureRecords = listOf(FailureRecord("blocked", 9_900L, "CONNECT_FAILED")),
            nowMillis = 10_000L,
            policy = policy,
        )
        assertEquals(original, servers)
    }

    @Test
    fun `a single server survives ranking unchanged`() {
        val only = server("only", uptimeMillis = 5L)
        assertEquals(listOf(only), ServerRanker.rank(listOf(only), emptyList(), 10_000L, policy))
    }

    @Test
    fun `equal servers are all preserved and keep their input order`() {
        val servers = listOf(server("b", displayName = "same"), server("a", displayName = "same"))

        assertEquals(listOf("b", "a"), ServerRanker.rank(servers, emptyList(), 0L, policy).map { it.id })
        assertEquals(listOf("a", "b"), ServerRanker.rank(servers.reversed(), emptyList(), 0L, policy).map { it.id })
    }
}