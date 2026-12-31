package com.freevpn.vpn

/**
 * Application-level IPv4 default-route policy.
 *
 * Guarantees that the IPv4 default route (0.0.0.0/0) reaches the
 * VpnService.Builder so ordinary IPv4 traffic is routed through the VPN even
 * when the server does not push it. It never duplicates a default route the
 * server already pushed, and leaves server-specific routes untouched: those
 * coexist with the default route and, being more specific, take precedence for
 * their own destinations.
 *
 * Pure Kotlin (no Android APIs), so the policy is unit-testable against
 * [OvpnTunProperties.TunTarget] without a device. One instance is owned per
 * [OvpnTunnel] session, so a fresh connection starts with no default route
 * recorded.
 */
class Ipv4DefaultRoutePolicy {
    private var defaultRouteApplied = false

    /**
     * Records a route that was applied to the target. Detects a server-pushed
     * default route so [ensureDefaultRoute] will not duplicate it.
     */
    fun onRouteApplied(address: String, prefixLength: Int) {
        if (address == "0.0.0.0" && prefixLength == 0) {
            defaultRouteApplied = true
        }
    }

    /**
     * Ensures the IPv4 default route is present on the target. Adds 0.0.0.0/0
     * when it has not been applied yet; a no-op otherwise (no duplicate).
     *
     * @return true when this call added the default route; false when a default
     *   route was already applied (server-pushed) or added by a previous call.
     */
    fun ensureDefaultRoute(target: OvpnTunProperties.TunTarget): Boolean {
        if (defaultRouteApplied) return false
        target.addRoute("0.0.0.0", 0)
        defaultRouteApplied = true
        return true
    }
}