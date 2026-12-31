package com.freevpn.data

import com.freevpn.data.model.ScoredServer

/**
 * Orders a scored server collection for display.
 *
 * Rules honoured:
 *  - Servers that publish the metric being sorted by come BEFORE servers that
 *    do not publish it (missing values sort last).
 *  - Sorting is stable: servers with equal values keep their previous relative
 *    order, so repeated sorts of the same list are deterministic.
 *  - The input list is never mutated; a new ordered list is returned.
 */
object ServerSorter {

    /** Returns a new list ordered according to [order]. */
    fun sort(items: List<ScoredServer>, order: ServerSortOrder): List<ScoredServer> {
        return items.sortedWith(comparatorFor(order))
    }

    private fun comparatorFor(order: ServerSortOrder): Comparator<ScoredServer> =
        when (order) {
            ServerSortOrder.RECOMMENDED ->
                orderComparator(ascending = false, extract = { it.qualityScore })
            ServerSortOrder.LOWEST_PING ->
                orderComparator(ascending = true, extract = { it.server.pingMillis })
            ServerSortOrder.HIGHEST_SPEED ->
                orderComparator(ascending = false, extract = { it.server.speedMbps })
            ServerSortOrder.HIGHEST_UPTIME ->
                orderComparator(ascending = false, extract = { it.server.uptimeMillis })
            ServerSortOrder.COUNTRY_NAME ->
                orderComparator(
                    ascending = true,
                    extract = { it.server.country.lowercase() },
                )
        }

    /**
     * Builds a comparator over a nullable value. Null values sort last; when
     * [ascending] is false larger values come first. Ties compare equal, which
     * keeps the sort stable.
     */
    private fun <T : Comparable<T>> orderComparator(
        ascending: Boolean,
        extract: (ScoredServer) -> T?,
    ): Comparator<ScoredServer> = Comparator { left, right ->
        val leftValue = extract(left)
        val rightValue = extract(right)
        when {
            leftValue == null && rightValue == null -> 0
            leftValue == null -> 1 // missing values go last
            rightValue == null -> -1
            ascending -> leftValue.compareTo(rightValue)
            else -> rightValue.compareTo(leftValue)
        }
    }
}