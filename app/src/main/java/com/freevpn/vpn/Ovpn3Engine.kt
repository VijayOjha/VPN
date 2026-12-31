package com.freevpn.vpn

/**
 * Thin facade over the native OpenVPN 3 core (libovpn3core.so).
 *
 * The external functions are declared directly on this object rather than in a
 * nested companion: Kotlin compiles an `object` member into a static method of
 * com.freevpn.vpn.Ovpn3Engine, which is exactly the symbol the JNI layer
 * exports (Java_com_freevpn_vpn_Ovpn3Engine_native*). Declaring them inside a
 * companion object would rename the symbols to Ovpn3Engine$Companion_* and the
 * native lookup would fail at runtime with UnsatisfiedLinkError.
 *
 * Handles: [create] returns a positive session handle, or a non-positive value
 * when the core could not bind the callback. Each handle must be [destroy]ed
 * exactly once; [start] may only be called once per handle.
 *
 * The profile is passed as decoded text and stays in memory: nothing here
 * writes it to disk, and the library is loaded once when the object is first
 * touched.
 */
object Ovpn3Engine {

    init {
        System.loadLibrary("ovpn3core")
    }

    /** Creates a session bound to [callback]; returns its handle, or a negative value. */
    fun create(callback: Ovpn3Callback): Long = nativeCreate(callback)

    /**
     * Starts connecting on the session's worker thread. [configContent] is the
     * decoded profile consumed verbatim; [username] and [password] are used only
     * when the profile does not autologin. An empty or oversized profile is
     * refused by the native layer without starting a thread.
     */
    fun start(handle: Long, configContent: String, username: String, password: String) {
        nativeStart(handle, configContent, username, password)
    }

    /** Asks the session to stop; asynchronous and safe from any thread. */
    fun stop(handle: Long) {
        nativeStop(handle)
    }

    /** Stops, joins the worker thread and destroys the session. */
    fun destroy(handle: Long) {
        nativeDestroy(handle)
    }

    /** Negotiated values as "ip4=.. gw4=.. mtu=.. tun=..", "" when unavailable. */
    fun connectionInfo(handle: Long): String = nativeConnectionInfo(handle)

    // --- JNI surface: static methods of com.freevpn.vpn.Ovpn3Engine ---------

    external fun nativeCreate(callback: Ovpn3Callback): Long

    external fun nativeStart(
        handle: Long,
        configContent: String,
        username: String,
        password: String,
    )

    external fun nativeStop(handle: Long)

    external fun nativeDestroy(handle: Long)

    external fun nativeConnectionInfo(handle: Long): String
}