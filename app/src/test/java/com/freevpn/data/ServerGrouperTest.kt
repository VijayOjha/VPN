package com.freevpn.data

import com.freevpn.data.model.ScoredServer
import com.freevpn.data.model.VpnServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies country grouping and within-country ranking without any Android or
 * network dependency, reusing the same scored-server shape the UI renders.
 */
class ServerGrouperTest {

    private fun scored(
        id: String,
        country: String,
        pingMillis: Int? = null,
        speedMbps: Double? = null,
        uptimeMillis: Long? = null,
        qualityScore: Int? = null,
    ): ScoredServer = ScoredServer(
        server = VpnServer(
            id = id,
            displayName = id,
            country = country,
            ipAddress = id,
            pingMillis = pingMillis,
            speedMbps = speedMbps,
            uptimeMillis = uptimeMillis,
        ),
        qualityScore = qualityScore,
    )

    @Test
    fun `sections are contiguous and ordered alphabetically ignoring case`() {
        val items = listOf(
            scored("a", "Japan"),
            scored("b", "australia"),
            scored("c", "Brazil"),
        )
        val grouped = ServerGrouper.group(items, ServerSortOrder.RECOMMENDED)
        assertEquals(listOf("b", "c", "a"), grouped.map { it.server.id })
    }

    @Test
    fun `within a section the chosen order ranks servers`() {
        val items = listOf(
            scored("low", "Japan", qualityScore = 20),
            scored("high", "Japan", qualityScore = 90),
        )
        val grouped = ServerGrouper.group(items, ServerSortOrder.RECOMMENDED)
        assertEquals(listOf("high", "low"), grouped.map { it.server.id })
    }

    @Test
    fun `lowest ping ranks within each country section`() {
        val items = listOf(
            scored("x", "Japan", pingMillis = 50),
            scored("y", "Japan", pingMillis = 10),
            scored("z", "Brazil", pingMillis = 30),
        )
        val grouped = ServerGrouper.group(items, ServerSortOrder.LOWEST_PING)
        // Sections alphabetical: Brazil then Japan; Japan ranked by ping.
        assertEquals(listOf("z", "y", "x"), grouped.map { it.server.id })
    }

    @Test
    fun `case variants of a country merge into one contiguous section`() {
        val items = listOf(
            scored("a", "Japan"),
            scored("b", "australia"),
            scored("c", "japan"),
        )
        val grouped = ServerGrouper.group(items, ServerSortOrder.RECOMMENDED)
        // One merged "japan" section, placed after "australia" alphabetically.
        assertEquals(listOf("b", "a", "c"), grouped.map { it.server.id })
    }

    @Test
    fun `input list is never mutated`() {
        val items = listOf(scored("a", "Japan"), scored("b", "australia"))
        ServerGrouper.group(items, ServerSortOrder.RECOMMENDED)
        assertEquals("a", items.first().server.id)
        assertEquals(2, items.size)
    }

    @Test
    fun `empty input stays empty`() {
        assertTrue(ServerGrouper.group(emptyList(), ServerSortOrder.RECOMMENDED).isEmpty())
    }

    @Test
    fun `the unknown sentinel section is pinned last`() {
        val items = listOf(
            scored("a", "Japan"),
            scored("b", "Unknown"),
            scored("c", "Brazil"),
        )
        val grouped = ServerGrouper.group(items, ServerSortOrder.RECOMMENDED)
        // Real countries alphabetical; the sentinel section last.
        assertEquals(listOf("c", "a", "b"), grouped.map { it.server.id })
    }

    @Test
    fun `a blank country section is pinned last`() {
        val items = listOf(
            scored("a", "Japan"),
            scored("b", ""),
            scored("c", "Brazil"),
        )
        val grouped = ServerGrouper.group(items, ServerSortOrder.RECOMMENDED)
        assertEquals(listOf("c", "a", "b"), grouped.map { it.server.id })
    }

    @Test
    fun `blank and sentinel sections both stay after real countries`() {
        val items = listOf(
            scored("a", "Japan"),
            scored("b", ""),
            scored("c", "Unknown"),
        )
        val grouped = ServerGrouper.group(items, ServerSortOrder.RECOMMENDED)
        // Japan first; the two no-country sections last (blank sorts before the
        // sentinel alphabetically).
        assertEquals(listOf("a", "b", "c"), grouped.map { it.server.id })
    }
}