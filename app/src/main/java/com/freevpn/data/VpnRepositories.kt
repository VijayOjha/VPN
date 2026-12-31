package com.freevpn.data

/**
 * Process-wide holder of the single [VpnRepository] instance.
 *
 * The UI factory installs it once; [com.freevpn.vpn.FreeVpnService] reads it to
 * record connection outcomes and to pick ranked retry candidates, so the service
 * never owns connection state and never re-fetches the published list to retry.
 * Like [com.freevpn.vpn.VpnStatus] it is a process-wide singleton holding nothing
 * but this reference: when no repository has been installed yet, the service
 * skips bookkeeping and candidate ranking instead of failing the command.
 */
object VpnRepositories {
    @Volatile
    private var installed: VpnRepository? = null

    /** Publishes the repository shared by the UI and the VPN service. */
    fun install(repository: VpnRepository) {
        installed = repository
    }

    /** The shared repository, or null before the UI installed one. */
    fun current(): VpnRepository? = installed
}