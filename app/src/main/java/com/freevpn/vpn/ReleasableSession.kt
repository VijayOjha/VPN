package com.freevpn.vpn

/**
 * A held native session, as far as releasing it is concerned.
 *
 * Implemented by the service's in-flight session so the release contract lives
 * in a pure class and can be unit-tested without Android APIs.
 */
internal interface ReleasableSession {
    /**
     * Native handle of the session. Non-positive when the core never bound one,
     * in which case no native call may be made for it.
     */
    val nativeHandle: Long

    /** Closes this session's tun descriptor. The core never closes it. */
    fun closeTun()
}