package com.freevpn.vpn

/**
 * Detects the native core's tight TUN-write error loop.
 *
 * After a failed connection the OpenVPN 3 worker can keep retrying tun writes
 * forever, flooding "TUN write exception: ..." through every callback. This
 * guard watches the core's log stream and reports the flood once per session:
 *
 *  - it counts *consecutive* lines carrying the write-error marker; any other
 *    line resets the count, so isolated transient errors never trip it,
 *  - once [threshold] consecutive errors arrive it reports [stuck] exactly
 *    once, and never reports the same session again.
 *
 * Pure Kotlin: no Android or native dependency, so it is unit-testable and can
 * run on the core's worker thread without throwing.
 */
class TunWriteErrorGuard(private val threshold: Int = DEFAULT_THRESHOLD) {

    /** True once the consecutive-error threshold has been reached. */
    val stuck: Boolean get() = reported

    private var consecutive = 0
    private var reported = false

    /**
     * Feeds one core log line. Returns true only on the transition into the
     * stuck state, i.e. exactly once per instance; later lines are ignored.
     */
    fun accept(line: String): Boolean {
        if (reported) return false
        if (line.contains(WRITE_ERROR_MARKER)) {
            consecutive++
            if (consecutive >= threshold) {
                reported = true
                return true
            }
            return false
        }
        consecutive = 0
        return false
    }

    companion object {
        /** Marker the native core logs for every failed tun write
          *  (openvpn/tun/tunio.hpp: "TUN write exception: ..."). */
        const val WRITE_ERROR_MARKER = "TUN write exception"

        /** Consecutive write errors that mark the loop as stuck. A healthy
          *  session emits none; the flood reaches this almost immediately. */
        const val DEFAULT_THRESHOLD = 25
    }
}