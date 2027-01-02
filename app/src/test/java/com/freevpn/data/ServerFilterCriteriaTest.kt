package com.freevpn.data

import com.freevpn.data.model.VpnServer
import org.junit.Assert.assertEquals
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
        displayName: String = "test-server",
        pingMillis: Int? = 10,
        speedMbps: Double? = 10.0,
        uptimeMillis: Long? = 1_000_000L,
    ): VpnServer = VpnServer(
        id = "test-server",
        displayName = displayName,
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
    fun `search query matches server name or country ignoring case`() {
        assertTrue(ServerFilterCriteria(query = "test").matches(server()))          // name
        assertTrue(ServerFilterCriteria(query = "japan").matches(server()))         // country
        assertTrue(ServerFilterCriteria(query = "JAP").matches(server(country = "Japan")))
        assertFalse(ServerFilterCriteria(query = "netherlands").matches(server(country = "Japan")))
    }

    @Test
    fun `blank search query matches everything and stays default`() {
        assertTrue(ServerFilterCriteria(query = "").matches(server()))
        assertTrue(ServerFilterCriteria(query = "   ").matches(server()))
        assertTrue(ServerFilterCriteria(query = "").isDefault)
        assertTrue(ServerFilterCriteria(query = "   ").isDefault)
    }

    @Test
    fun `active search query makes the criteria non-default`() {
        assertFalse(ServerFilterCriteria(query = "japan").isDefault)
    }

    @Test
    fun `conditions combine and all must hold`() {
        val criteria = ServerFilterCriteria(country = "Japan", requirePublishedPing = true)
        assertTrue(criteria.matches(server(country = "Japan", pingMillis = 25)))
        assertFalse(criteria.matches(server(country = "Netherlands", pingMillis = 25)))
        assertFalse(criteria.matches(server(country = "Japan", pingMillis = null)))
    }

    @Test
    fun `single country selection keeps only that country's servers`() {
        val servers = listOf(
            server(country = "Japan"),
            server(country = "Netherlands"),
            server(country = "Brazil"),
        )
        val displayed = servers.filter { ServerFilterCriteria(country = "Japan").matches(it) }
        assertEquals(1, displayed.size)
        assertEquals("Japan", displayed.first().country)
    }

    @Test
    fun `re-selecting the country filters to the newly chosen country`() {
        val servers = listOf(server(country = "Japan"), server(country = "Netherlands"))
        val japanOnly = servers.filter { ServerFilterCriteria(country = "Japan").matches(it) }
        val netherlandsOnly = servers.filter { ServerFilterCriteria(country = "Netherlands").matches(it) }
        assertEquals(listOf("Japan"), japanOnly.map { it.country })
        assertEquals(listOf("Netherlands"), netherlandsOnly.map { it.country })
    }

    @Test
    fun `cleared country selection restores every server`() {
        val servers = listOf(server(country = "Japan"), server(country = "Netherlands"))
        val criteria = ServerFilterCriteria()
        val displayed = servers.filter { criteria.matches(it) }
        assertEquals(2, displayed.size)
        assertTrue(criteria.isDefault)
    }

    @Test
    fun `country and search query must both hold`() {
        val servers = listOf(
            server(country = "Japan", displayName = "tokyo-1"),
            server(country = "Japan", displayName = "osaka-1"),
            server(country = "Netherlands", displayName = "tokyo-1"),
        )
        val criteria = ServerFilterCriteria(country = "Japan", query = "tokyo")
        val displayed = servers.filter { criteria.matches(it) }
        assertEquals(1, displayed.size)
        assertEquals("Japan", displayed.first().country)
        assertEquals("tokyo-1", displayed.first().displayName)
    }

    @Test
    fun `a country that matches no published server yields an empty display`() {
        val servers = listOf(server(country = "Japan"), server(country = "Netherlands"))
        val displayed = servers.filter { ServerFilterCriteria(country = "Atlantis").matches(it) }
        assertTrue(displayed.isEmpty())
    }
}