package com.freevpn.data.model

import com.freevpn.data.model.VpnServer

/**
 * Outcome of fetching and processing a public server list.
 *
 * Kept separate from [VpnServer] so the UI can distinguish "no servers were
 * published" from "the request failed" without inspecting exception types.
 */
sealed class ServerListResult {
    /** Servers were published and passed validation. */
    data class Success(val servers: List<VpnServer>) : ServerListResult()

    /** The request succeeded but the published list contained no usable server. */
    data object Empty : ServerListResult()

    /** The request or the response could not be processed. */
    data class Failure(val message: String) : ServerListResult()
}