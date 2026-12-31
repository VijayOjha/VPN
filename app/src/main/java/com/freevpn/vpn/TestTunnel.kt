package com.freevpn.vpn

import android.net.VpnService

/**
 * Owns the virtual network descriptor for the test tunnel.
 *
 * Lifecycle guarantees:
 *  - a tunnel is never established twice: a second [establish] while a
 *    descriptor is open is a no-op that keeps the existing tunnel,
 *  - [close] releases the descriptor exactly once and is safe to call when
 *    nothing is open, so cleanup paths can never double-close or crash,
 *  - an invalid configuration is refused before any Android API is touched.
 *
 * The descriptor is held as [AutoCloseable] so the cleanup logic stays
 * unit-testable without Android APIs; [establish] is verified on a device.
 */
class TestTunnel(private val configuration: TunnelConfiguration) {
    private var descriptor: AutoCloseable? = null

    /** True only while the tunnel descriptor is open. */
    val isEstablished: Boolean get() = descriptor != null

    /**
     * Establishes the tunnel.
     *
     * @return true only when a descriptor was created; false when the
     *   configuration is invalid or [VpnService.Builder.establish] fails.
     */
    fun establish(service: VpnService): Boolean {
        // Duplicate-establishment guard: never build a second tunnel.
        if (descriptor != null) return true
        if (configuration.validate().isNotEmpty()) return false

        val parsedRoutes = configuration.routes.mapNotNull { TunnelConfiguration.parseCidr(it) }
        if (parsedRoutes.size != configuration.routes.size) return false

        return runCatching {
            val builder = service.Builder()
            builder.setSession(configuration.sessionName)
            builder.setMtu(configuration.mtu)
            builder.addAddress(configuration.interfaceAddress, configuration.interfacePrefixLength)
            for (route in parsedRoutes) {
                builder.addRoute(route.first, route.second)
            }
            // Public resolver outside the tunnel routes: DNS keeps resolving over
            // the physical network, so the test tunnel cannot black-hole name
            // resolution (an unimplemented engine must not receive DNS queries).
            configuration.dnsServers.forEach { builder.addDnsServer(it) }

            val opened = builder.establish()
            descriptor = opened
            opened != null
        }.getOrDefault(false)
    }

    /** Releases the descriptor exactly once; safe when nothing is open. */
    fun close() {
        val open = descriptor
        descriptor = null
        runCatching { open?.close() }
    }

    /** Test-only seam: installs a stand-in descriptor without Android APIs. */
    internal fun setDescriptorForTesting(descriptor: AutoCloseable?) {
        this.descriptor = descriptor
    }
}