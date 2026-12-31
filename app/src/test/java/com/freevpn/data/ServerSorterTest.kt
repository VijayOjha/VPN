package com.freevpn.data

import com.freevpn.data.model.ScoredServer
import com.freevpn.data.model.VpnServer
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure-JVM tests for display ordering of scored servers.
 *
 * The rules under test: published values sort first, missing values sort last,
 * ties keep their previous relative order, and the input list is never mutated.
 */
class ServerSorterTest {

    private fun scored(
        id: String,
        pingMillis: Int? = null,
        speedMbps: Double? = null,
        uptimeMillis: Long? = null,
        country: String = "Unknown",
        qualityScore: Int? = null,
    ): ScoredServer = ScoredServer(
        server = VpnServer(
            id = id,
            displayName = id,
            country = country,
            pingMillis = pingMillis,
            speedMbps = speedMbps,
            uptimeMillis = uptimeMillis,
        ),
        qualityScore = qualityScore,
    )

    @Test
    fun `recommended order ranks the highest estimate first`() {
        val items = listOf(
            scored("a", qualityScore = 40),
            scored("b", qualityScore = 90),
            scored("c", qualityScore = 70),
        )
        val sorted = ServerSorter.sort(items, ServerSortOrder.RECOMMENDED)
        assertEquals(listOf("b", "c", "a"), sorted.map { it.server.id })
    }

    @Test
    fun `recommended order puts servers without an estimate last`() {
        val items = listOf(
            scored("a", qualityScore = null),
            scored("b", qualityScore = 50),
        )
        val sorted = ServerSorter.sort(items, ServerSortOrder.RECOMMENDED)
        assertEquals("b", sorted.first().server.id)
        assertEquals("a", sorted.last().server.id)
    }

    @Test
    fun `lowest ping ranks smaller ping first and unpublished ping last`() {
        val items = listOf(
            scored("a", pingMillis = 30),
            scored("b", pingMillis = null),
            scored("c", pingMillis = 10),
        )
        val sorted = ServerSorter.sort(items, ServerSortOrder.LOWEST_PING)
        assertEquals(listOf("c", "a", "b"), sorted.map { it.server.id })
    }

    @Test
    fun `highest speed ranks larger speed first and unpublished speed last`() {
        val items = listOf(
            scored("a", speedMbps = 5.0),
            scored("b", speedMbps = null),
            scored("c", speedMbps = 100.0),
        )
        val sorted = ServerSorter.sort(items, ServerSortOrder.HIGHEST_SPEED)
        assertEquals(listOf("c", "a", "b"), sorted.map { it.server.id })
    }

    @Test
    fun `highest uptime ranks longer uptime first and unpublished uptime last`() {
        val items = listOf(
            scored("a", uptimeMillis = 100L),
            scored("b", uptimeMillis = null),
            scored("c", uptimeMillis = 900L),
        )
        val sorted = ServerSorter.sort(items, ServerSortOrder.HIGHEST_UPTIME)
        assertEquals(listOf("c", "a", "b"), sorted.map { it.server.id })
    }

    @Test
    fun `country order is alphabetical ignoring case`() {
        val items = listOf(
            scored("a", country = "Japan"),
            scored("b", country = "australia"),
            scored("c", country = "Brazil"),
        )
        val sorted = ServerSorter.sort(items, ServerSortOrder.COUNTRY_NAME)
        assertEquals(listOf("b", "c", "a"), sorted.map { it.server.id })
    }

    @Test
    fun `ties keep the previous relative order`() {
        val items = listOf(
            scored("first", pingMillis = 20),
            scored("second", pingMillis = 20),
        )
        val sorted = ServerSorter.sort(items, ServerSortOrder.LOWEST_PING)
        assertEquals("first", sorted.first().server.id)
        assertEquals("second", sorted.last().server.id)
    }

    @Test
    fun `sorting returns a new list and leaves the input untouched`() {
        val items = listOf(
            scored("a", pingMillis = 30),
            scored("b", pingMillis = 10),
        )
        val sorted = ServerSorter.sort(items, ServerSortOrder.LOWEST_PING)
        assertEquals("b", sorted.first().server.id)
        assertEquals("a", items.first().server.id) // input order preserved
    }
}