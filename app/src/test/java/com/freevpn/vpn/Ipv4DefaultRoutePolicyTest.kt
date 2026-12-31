package com.freevpn.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IPv4 default-route policy against a fake platform target: no Android APIs are
 * touched, so the guarantee is checked on the JVM.
 *
 * The policy must add 0.0.0.0/0 when the server pushed no default route, must
 * not duplicate a server-pushed default route, and must leave server-specific
 * routes in place alongside the default route.
 */
class Ipv4DefaultRoutePolicyTest {
    private class RecordingTarget : OvpnTunProperties.TunTarget {
        val routes = mutableListOf<String>()
        override fun setSessionName(name: String) {}
        override fun setMtu(mtu: Int) {}
        override fun addAddress(address: String, prefixLength: Int) {}
        override fun addRoute(address: String, prefixLength: Int) {
            routes += "$address/$prefixLength"
        }
        override fun addExcludedRoute(address: String, prefixLength: Int) {}
        override fun addDnsServer(server: String) {}
        override fun addSearchDomain(domain: String) {}
        override fun ignore(description: String) {}
    }

    @Test
    fun defaultRouteIsAppliedWhenServerPushedNoDefault() {
        val target = RecordingTarget()
        val policy = Ipv4DefaultRoutePolicy()
        // Server pushed only a specific subnet, never a default route.
        policy.onRouteApplied("10.100.0.0", 24)
        target.addRoute("10.100.0.0", 24)

        val added = policy.ensureDefaultRoute(target)
        assertTrue(added)
        assertEquals(listOf("10.100.0.0/24", "0.0.0.0/0"), target.routes)
    }

    @Test
    fun defaultRouteIsNotDuplicatedWhenServerPushedDefault() {
        val target = RecordingTarget()
        val policy = Ipv4DefaultRoutePolicy()
        // Server pushed the default route itself.
        policy.onRouteApplied("0.0.0.0", 0)
        target.addRoute("0.0.0.0", 0)

        val added = policy.ensureDefaultRoute(target)
        assertFalse(added)
        assertEquals(listOf("0.0.0.0/0"), target.routes) // only the server's
    }

    @Test
    fun serverSpecificRoutesArePreservedAlongsideDefaultRoute() {
        val target = RecordingTarget()
        val policy = Ipv4DefaultRoutePolicy()
        policy.onRouteApplied("10.0.0.0", 8)
        target.addRoute("10.0.0.0", 8)
        policy.onRouteApplied("192.0.2.0", 24)
        target.addRoute("192.0.2.0", 24)

        val added = policy.ensureDefaultRoute(target)
        assertTrue(added)
        assertEquals(listOf("10.0.0.0/8", "192.0.2.0/24", "0.0.0.0/0"), target.routes)
    }

    @Test
    fun ensureDefaultRouteIsIdempotent() {
        val target = RecordingTarget()
        val policy = Ipv4DefaultRoutePolicy()
        assertTrue(policy.ensureDefaultRoute(target))
        assertFalse(policy.ensureDefaultRoute(target)) // second call is a no-op
        assertEquals(listOf("0.0.0.0/0"), target.routes)
    }
}