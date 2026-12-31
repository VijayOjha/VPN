package com.freevpn.vpn

/**
 * Releases a held native OpenVPN 3 session exactly once, in the only safe order.
 *
 * Order: the native session is destroyed first -- which stops it and joins its
 * worker -- and only then is the tun descriptor closed. Closing the descriptor
 * while the worker may still write to it would make the core tight-loop on
 * failed TUN writes, so the two steps must never be inverted.
 *
 * Exactly once: a session is released at most one time however many exit paths
 * ask for it (user disconnect, engine failure, exhausted retries, superseding
 * connect, service destruction). Identity is what is deduplicated, never the
 * handle: the native registry hands out handles by registry size, so a handle
 * can be reused by a later session and must not be judged by an earlier one.
 *
 * Best effort: a failing native destroy is reported, but the tun descriptor is
 * closed anyway, so a wedged or rejected core session cannot leak the descriptor
 * together with itself.
 *
 * Thread-safe: the connect command, the disconnect command, the core's late
 * failure events and the service's destruction all race for the same session.
 *
 * Free of Android classes, so the ordering and once-only contract are
 * unit-testable.
 */
internal class SessionTeardown(private val destroyNative: (Long) -> Unit) {
    private val lock = Any()

    /** Sessions already released, compared by identity. */
    private val released = HashSet<ReleasableSession>()

    /**
     * Releases [session]: native core first, tun descriptor second.
     *
     * @return true when this call performed the release, false when it was a
     *   duplicate ([session] was null or already released). The session is
     *   recorded before the work starts, so a failed release is never retried:
     *   its handle may already have been reused by a newer session.
     * @throws the first failure the release met, after both steps ran.
     */
    fun release(session: ReleasableSession?): Boolean {
        if (session == null) return false
        synchronized(lock) {
            if (!released.add(session)) return false
        }
        var failure: Throwable? = null
        try {
            // A session the core never bound has no native side to stop.
            if (session.nativeHandle > 0L) destroyNative(session.nativeHandle)
        } catch (t: Throwable) {
            failure = t
        }
        try {
            session.closeTun()
        } catch (t: Throwable) {
            if (failure == null) failure = t
        }
        if (failure != null) throw failure
        return true
    }

    /** True once [session] has been released, by any caller. */
    fun isReleased(session: ReleasableSession): Boolean = synchronized(lock) {
        session in released
    }
}