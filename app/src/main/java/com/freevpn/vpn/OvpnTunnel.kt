package com.freevpn.vpn

import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import java.net.InetAddress

/**
 * Owns the tun descriptor of one OpenVPN 3 session and is the callback object
 * handed to the native core.
 *
 * Ownership rules:
 *  - every tun property the core publishes is applied to this session's
 *    [VpnService.Builder] as it arrives, in arrival order,
 *  - the descriptor is opened inside [establishTun] (called by the core once the
 *    properties are complete) and its fd is handed back to the core,
 *  - the descriptor is closed exactly once by [close]; the native core never
 *    closes it, so every exit path closes it here,
 *  - a repeated [establishTun] replaces the previous descriptor instead of
 *    leaking it,
 *  - callback bodies never throw: the core calls them from its worker thread,
 *    where an exception would escape into native code,
 *  - the core's log lines are watched for a tight TUN-write error loop and
 *    reported once per session through [onTunWriteStuck].
 */
class OvpnTunnel(private val service: VpnService) : Ovpn3Callback {

    /** Core events, delivered on the session's worker thread. */
    var onEvent: ((name: String, info: String, error: Boolean, fatal: Boolean) -> Unit)? = null

    /** Diagnostic lines from the core and from refused tun properties. */
    var onLog: ((String) -> Unit)? = null

    /** Reports the core's tight TUN-write error loop once per session. Called
      *  on the session's worker thread, so the handler must never throw. */
    var onTunWriteStuck: (() -> Unit)? = null

    private val builder = service.Builder()
    private var descriptor: ParcelFileDescriptor? = null

    /** DNS servers actually applied to the builder, in arrival order. */
    private val appliedDnsServers = mutableListOf<String>()

    /** Application-level IPv4 default-route guarantee; never duplicates a
     *  server-pushed 0.0.0.0/0. One instance per session. */
    private val defaultRoutePolicy = Ipv4DefaultRoutePolicy()

    /** Counts the core's consecutive TUN write errors and reports the tight
      *  write-error loop exactly once per session. */
    private val tunWriteGuard = TunWriteErrorGuard()

    /** True while the tun descriptor is open. */
    val isEstablished: Boolean get() = descriptor != null

    /** True when at least one DNS server was applied to the builder. */
    val hasDnsServer: Boolean get() = appliedDnsServers.isNotEmpty()

    override fun onEvent(name: String, info: String, error: Boolean, fatal: Boolean) {
        runCatching { onEvent?.invoke(name, info, error, fatal) }
    }

    override fun onLog(text: String) {
        // Never throws into native code; the stuck report is best-effort too.
        runCatching {
            onLog?.invoke(text)
            if (tunWriteGuard.accept(text)) onTunWriteStuck?.invoke()
        }
    }

    override fun onTunLine(line: String) {
        // Builder calls reject malformed input, so a refusal is logged rather
        // than allowed to propagate into the native callback.
        runCatching { OvpnTunProperties.apply(builderTarget, line) }
            .onFailure { onLog?.invoke("tun property refused: ${it.message}") }
    }

    override fun establishTun(): Int {
        closeDescriptor()
        // Guarantee IPv4 default routing before the tunnel opens, so ordinary
        // IPv4 traffic is routed through the VPN even when the server pushed no
        // default route. No-op when the server already pushed 0.0.0.0/0 (no
        // duplicate); server-specific routes are left untouched. Applied before
        // establish(), so routing is in place before the core reports CONNECTED.
        defaultRoutePolicy.ensureDefaultRoute(builderTarget)
        return try {
            val opened = builder.establish()
            descriptor = opened
            opened?.fd ?: -1
        } catch (t: Throwable) {
            onLog?.invoke("tun establish failed: ${t.message}")
            -1
        }
    }

    override fun protectSocket(fd: Int): Boolean = try {
        service.protect(fd)
        true
    } catch (t: Throwable) {
        onLog?.invoke("socket protect failed: ${t.message}")
        false
    }

    /** Releases the descriptor exactly once; safe when none is open. */
    fun close() = closeDescriptor()

    private fun closeDescriptor() {
        val open = descriptor
        descriptor = null
        runCatching { open?.close() }
    }

    /** Publishes onto the platform builder; unsupported properties are logged. */
    private val builderTarget = object : OvpnTunProperties.TunTarget {
        override fun setSessionName(name: String) {
            builder.setSession(name)
        }

        override fun setMtu(mtu: Int) {
            builder.setMtu(mtu)
        }

        override fun addAddress(address: String, prefixLength: Int) {
            builder.addAddress(address, prefixLength)
            onLog?.invoke("tun address applied: $address/$prefixLength")
        }

        override fun addRoute(address: String, prefixLength: Int) {
            builder.addRoute(address, prefixLength)
            // Record the route so a server-pushed default route suppresses the
            // application-added one (no duplicate). Server-specific routes are
            // left in place and coexist with the default route.
            defaultRoutePolicy.onRouteApplied(address, prefixLength)
            val isDefaultRoute = address == "0.0.0.0" && prefixLength == 0
            onLog?.invoke(
                if (isDefaultRoute) "tun route applied: $address/$prefixLength (IPv4 default route)"
                else "tun route applied: $address/$prefixLength",
            )
        }

        override fun addExcludedRoute(address: String, prefixLength: Int) {
            // VpnService.Builder#excludeRoute and android.net.IpPrefix are API
            // 33; there is no platform equivalent below it, so the property is
            // reported instead of silently widening the tunnel.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                onLog?.invoke(
                    "tun property not supported by Android: exclude_route " +
                        "$address/$prefixLength (requires API 33)",
                )
                return
            }
            // The parser only hands over canonical IPv4 literals, so getByName
            // yields an Inet4Address here; prefix length stays 0..32.
            builder.excludeRoute(IpPrefix(InetAddress.getByName(address), prefixLength))
        }

        override fun addDnsServer(server: String) {
            builder.addDnsServer(server)
            appliedDnsServers += server
            onLog?.invoke("tun dns server applied: $server")
        }

        override fun addSearchDomain(domain: String) {
            builder.addSearchDomain(domain)
        }

        override fun ignore(description: String) {
            onLog?.invoke("tun property not supported by Android: $description")
        }
    }
}