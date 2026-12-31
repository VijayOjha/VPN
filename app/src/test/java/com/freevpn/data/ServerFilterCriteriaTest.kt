package com.freevpn.data

import com.freevpn.data.model.VpnServer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the display filter criteria.
 *
 * Filtering only decides what is shown; the source collection is untouched,
 * and the default criteria must match every server.
 */
class ServerFilterCriteriaTest {

    private fun server(
        country: String = "Japan",
        pingMillis: Int? = 10,
        speedMbps: Double? = 10.0,
        uptimeMillis: Long? = 1_000_000L,
    ): VpnServer = VpnServer(
        id = "test-server",
        displayName = "test-server",
        country = country,
        pingMillis = pingMillis,
        speedMbps = speedMbps,
        uptimeMillis = uptimeMillis,
    )

    @Test
    fun `default criteria are the unfiltered state and match every server`() {
        val criteria = ServerFilterCriteria()
        assertTrue(criteria.isDefault)
        assertTrue(criteria.matches(server()))
        assertTrue(criteria.matches(server(pingMillis = null, speedMbps = null, uptimeMillis = null)))
    }

    @Test
    fun `any active condition makes the criteria non-default`() {
        assertFalse(ServerFilterCriteria(country = "Japan").isDefault)
        assertFalse(ServerFilterCriteria(requirePublishedPing = true).isDefault)
        assertFalse(ServerFilterCriteria(requirePublishedSpeed = true).isDefault)
        assertFalse(ServerFilterCriteria(minUptimeMillis = 1L).isDefault)
    }

    @Test
    fun `country matching ignores case`() {
        assertTrue(ServerFilterCriteria(country = "japan").matches(server(country = "Japan")))
        assertTrue(ServerFilterCriteria(country = "JAPAN").matches(server(country = "japan")))
        assertFalse(ServerFilterCriteria(country = "Netherlands").matches(server(country = "Japan")))
    }

    @Test
    fun `requirePublishedPing excludes servers without published ping`() {
        val criteria = ServerFilterCriteria(requirePublishedPing = true)
        assertTrue(criteria.matches(server(pingMillis = 25)))
        assertFalse(criteria.matches(server(pingMillis = null)))
    }

    @Test
    fun `requirePublishedSpeed excludes servers without published speed`() {
        val criteria = ServerFilterCriteria(requirePublishedSpeed = true)
        assertTrue(criteria.matches(server(speedMbps = 5.0)))
        assertFalse(criteria.matches(server(speedMbps = null)))
    }

    @Test
    fun `uptime threshold excludes unpublished uptime and shorter uptime`() {
        val criteria = ServerFilterCriteria(minUptimeMillis = 86_400_000L)
        assertTrue(criteria.matches(server(uptimeMillis = 86_400_000L))) // boundary counts
        assertTrue(criteria.matches(server(uptimeMillis = 604_800_000L)))
        assertFalse(criteria.matches(server(uptimeMillis = 86_399_999L)))
        assertFalse(criteria.matches(server(uptimeMillis = null)))
    }

    @Test
    fun `conditions combine and all must hold`() {
        val criteria = ServerFilterCriteria(country = "Japan", requirePublishedPing = true)
        assertTrue(criteria.matches(server(country = "Japan", pingMillis = 25)))
        assertFalse(criteria.matches(server(country = "Netherlands", pingMillis = 25)))
        assertFalse(criteria.matches(server(country = "Japan", pingMillis = null)))
    }
}