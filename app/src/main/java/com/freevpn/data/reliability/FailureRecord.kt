package com.freevpn.data.reliability

/**
 * One recorded connection outcome for a single server.
 *
 * Recorded only for failures that are attributable to the server (a failed
 * handshake, rejected profile, credential rejection). Local engine problems are
 * never attributed to a server, so they are not stored here. [timestampMillis]
 * is wall-clock milliseconds; [reason] is a short human-readable cause used for
 * diagnostics and for ranking decisions, never a secret.
 */
data class FailureRecord(
    /** Stable server identifier (the parser pins a server's id to its IP). */
    val serverId: String,
    /** Wall-clock milliseconds when the failure happened. */
    val timestampMillis: Long,
    /** Short cause label (e.g. "CONNECT_FAILED"), never sensitive data. */
    val reason: String,
)