package com.freevpn.vpn

/**
 * Classification of a failed connection attempt.
 *
 * [retryable] decides whether the loop may try another server; [serverAttributable]
 * decides whether the failure is recorded against a server at all. Local/native
 * problems are neither retried nor blamed on a server. Authentication and config
 * failures are never retried because repeating them cannot succeed.
 */
enum class ConnectFailure(
    /** Whether another server may be tried for this failure. */
    val retryable: Boolean,
    /** Whether the failure should be recorded against the selected server. */
    val serverAttributable: Boolean,
) {
    /** The selected server published no usable profile: nothing to retry. */
    CONFIG_UNAVAILABLE(false, true),
    /** The core rejected the profile: a config problem, not worth retrying. */
    INVALID_CONFIG(false, true),
    /** Authentication/credential failure: retrying will not help. */
    AUTH_FAILED(false, true),
    /** The tunnel failed to come up: worth retrying on another server. */
    CONNECTION_FAILED(true, true),
    /** The native core itself is unavailable: local, not server-attributable. */
    NATIVE_UNAVAILABLE(false, false),
}