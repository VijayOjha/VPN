package com.freevpn.data

import com.freevpn.data.model.ScoredServer

/**
 * Arranges the displayed server collection into contiguous country sections.
 *
 * Sections are ordered alphabetically by country (case-insensitive); inside a
 * section the chosen [ServerSortOrder] applies, so the quality estimate, ping,
 * speed and uptime ranking decides the order within each country. Grouping only
 * rearranges what was handed in: no server is dropped, invented, or mutated, and
 * the input list is never touched. Sections with no known country (a blank
 * country, or the parser's "Unknown" sentinel) are pinned last, after every
 * real country.
 */
object ServerGrouper {

    /** Returns a new list with servers grouped into contiguous country sections. */
    fun group(items: List<ScoredServer>, order: ServerSortOrder): List<ScoredServer> {
        if (items.isEmpty()) return emptyList()

        // Key by the lowercased, trimmed country so case variants of the same
        // country merge into one section; keep the first published spelling.
        val sections = LinkedHashMap<String, Pair<String, MutableList<ScoredServer>>>()
        for (item in items) {
            val country = item.server.country.trim()
            val key = country.lowercase()
            val existing = sections[key]
            if (existing == null) {
                sections[key] = country to mutableListOf(item)
            } else {
                existing.second += item
            }
        }

        val grouped = ArrayList<ScoredServer>(items.size)
        // Real countries alphabetical; sections with no known country pinned last.
        for (section in sections.values.sortedWith(
            compareBy({ UnknownCountry.isUnknown(it.first) }, { it.first.lowercase() })
        ) ) {
            grouped += ServerSorter.sort(section.second, order)
        }
        return grouped
    }
}