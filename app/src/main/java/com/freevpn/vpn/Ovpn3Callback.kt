package com.freevpn.vpn

/**
 * Callback surface the native OpenVPN 3 core calls back into Kotlin.
 *
 * The signatures are fixed by the method ids the JNI layer caches at session
 * creation:
 *   onEvent(String, String, boolean, boolean)
 *   onLog(String)
 *   onTunLine(String)
 *   establishTun() -> int
 *   protectSocket(int) -> boolean
 * Renaming a method or changing a parameter type here breaks the native lookup
 * at runtime (the session creation throws IllegalStateException), so the Kotlin
 * side and native/jni/ovpn3_jni.cpp must always be edited together.
 *
 * Event names published by the core: CONNECTION_INFO, PROFILE_REJECTED,
 * CREDS_FAILED, CONNECT_FAILED (errors carry error=true) and ACC_EVENT.
 */
interface Ovpn3Callback {
    /** Core event. [fatal] marks an event that ends the session. */
    fun onEvent(name: String, info: String, error: Boolean, fatal: Boolean)

    /** Diagnostic log line from the core. */
    fun onLog(text: String)

    /**
     * One tun property, as a flat whitespace-separated line (the native build
     * has no JSON dependency). See [OvpnTunProperties] for the formats.
     */
    fun onTunLine(line: String)

    /**
     * Opens the tun descriptor with every property published so far and
     * returns its file descriptor, or -1 when it cannot be opened. The
     * descriptor stays owned by Kotlin: the native core never closes it.
     */
    fun establishTun(): Int

    /**
     * Excludes a transport socket from the tunnel. Returning true tells the
     * core the socket is unprotected; a failure must never abort the session.
     */
    fun protectSocket(fd: Int): Boolean
}