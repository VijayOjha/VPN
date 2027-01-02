package com.freevpn.data

import com.freevpn.data.model.VpnServer

/**
 * User-selected conditions a published server must satisfy to be displayed.
 *
 * Filtering never removes servers from the repository or the source collection;
 * it only decides which entries of the already-loaded list are shown. An empty
 * (default) criteria matches every server, so clearing filters restores the
 * original collection untouched.
 *
 * Notes on missing values:
 *  - [requirePublishedPing] / [requirePublishedSpeed] keep only servers whose
 *    ping / speed figure is actually published.
 *  - [minUptimeMillis] keeps only servers that publish an uptime at least that
 *    long. A server without published uptime cannot demonstrate that it meets
 *    the minimum, so it is excluded while the threshold is active.
 */
data class ServerFilterCriteria(
    /** Exact published country name to keep, or null for "any country". */
    val country: String? = null,
    /** Substring matched against server name and country (case-insensitive),
     *  or null/blank when no search is active. */
    val query: String? = null,
    /** Keep only servers with published ping information. */
    val requirePublishedPing: Boolean = false,
    /** Keep only servers with published speed information. */
    val requirePublishedSpeed: Boolean = false,
    /** Minimum published uptime in milliseconds, or null for no minimum. */
    val minUptimeMillis: Long? = null,
) {
    /** True when no filter condition is active (the default, unfiltered state). */
    val isDefault: Boolean
        get() = country == null &&
            query.isNullOrBlank() &&
            !requirePublishedPing &&
            !requirePublishedSpeed &&
            minUptimeMillis == null

    /** Whether [server] satisfies every active condition. */
    fun matches(server: VpnServer): Boolean {
        val query = this.query?.trim().orEmpty()
        if (query.isNotEmpty() &&
            !server.displayName.contains(query, ignoreCase = true) &&
            !server.country.contains(query, ignoreCase = true)
        ) {
            return false
        }
        if (country != null && !server.country.equals(country, ignoreCase = true)) {
            return false
        }
        if (requirePublishedPing && server.pingMillis == null) {
            return false
        }
        if (requirePublishedSpeed && server.speedMbps == null) {
            return false
        }
        if (minUptimeMillis != null) {
            val uptime = server.uptimeMillis
            if (uptime == null || uptime < minUptimeMillis) {
                return false
            }
        }
        return true
    }
}