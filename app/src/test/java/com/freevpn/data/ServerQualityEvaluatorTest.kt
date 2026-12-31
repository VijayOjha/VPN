package com.freevpn.data

import com.freevpn.data.model.VpnServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure-JVM tests for the published-metric quality estimate.
 *
 * The evaluator builds its number only from figures the source publishes;
 * these tests pin down null handling, renormalisation, clamping and rounding.
 */
class ServerQualityEvaluatorTest {

    private fun server(
        pingMillis: Int? = null,
        speedMbps: Double? = null,
        uptimeMillis: Long? = null,
        vpnSessions: Int? = null,
    ): VpnServer = VpnServer(
        id = "test-server",
        displayName = "test-server",
        country = "Testland",
        pingMillis = pingMillis,
        speedMbps = speedMbps,
        uptimeMillis = uptimeMillis,
        vpnSessions = vpnSessions,
    )

    @Test
    fun `returns null when the source publishes nothing`() {
        assertNull(ServerQualityEvaluator.score(server()))
    }

    @Test
    fun `scores best published figures at 100`() {
        val score = ServerQualityEvaluator.score(
            server(pingMillis = 0, speedMbps = 100.0, uptimeMillis = 2_592_000_000L, vpnSessions = 0),
        )
        assertEquals(100, score)
    }

    @Test
    fun `scores worst published figures at 0`() {
        val score = ServerQualityEvaluator.score(
            server(pingMillis = 100_000, speedMbps = 0.0, uptimeMillis = 0L, vpnSessions = 10_000),
        )
        assertEquals(0, score)
    }

    @Test
    fun `renormalises weights across published metrics only`() {
        // A single metric at half scale scores 50: the missing metrics do not
        // dilute it (nor count as zeros).
        assertEquals(50, ServerQualityEvaluator.score(server(pingMillis = 250)))
        assertEquals(50, ServerQualityEvaluator.score(server(speedMbps = 50.0)))
        assertEquals(50, ServerQualityEvaluator.score(server(uptimeMillis = 1_296_000_000L)))
        assertEquals(50, ServerQualityEvaluator.score(server(vpnSessions = 50)))
    }

    @Test
    fun `clamps outliers so extreme values cannot dominate`() {
        // A 1 000 000 ms ping clamps to the 500 ms bound (contributes 0) while a
        // 100 Mbps speed keeps its full weight: 30 / 65 * 100 -> 46.
        val score = ServerQualityEvaluator.score(server(pingMillis = 1_000_000, speedMbps = 100.0))
        assertEquals(46, score)
    }

    @Test
    fun `clamps extreme session counts to zero contribution`() {
        assertEquals(0, ServerQualityEvaluator.score(server(vpnSessions = 10_000)))
    }

    @Test
    fun `rounds the weighted percentage to the nearest integer`() {
        // Ping 3 ms -> 99.4 percent -> 99.
        assertEquals(99, ServerQualityEvaluator.score(server(pingMillis = 3)))
    }
}