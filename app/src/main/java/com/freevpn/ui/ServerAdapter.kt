package com.freevpn.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.freevpn.R
import com.freevpn.data.model.ScoredServer
import com.freevpn.data.model.VpnServer
import com.freevpn.data.vpn.ConfigPreparationStatus
import com.freevpn.data.vpn.OpenvpnConfigPreparer
import com.freevpn.databinding.ItemVpnServerBinding
import java.util.Locale

/**
 * Renders the published server list.
 *
 * Every value shown comes from the published record; fields VPNGate does not
 * publish are simply omitted instead of being filled with placeholders.
 */
class ServerAdapter(
    private val onServerClick: (VpnServer) -> Unit,
) : RecyclerView.Adapter<ServerAdapter.ServerViewHolder>() {

    private var servers: List<ScoredServer> = emptyList()

    fun submit(newServers: List<ScoredServer>) {
        servers = newServers
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = servers.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ServerViewHolder {
        val binding = ItemVpnServerBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ServerViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ServerViewHolder, position: Int) {
        val scored = servers[position]
        val server = scored.server
        val context = holder.binding.root.context

        holder.binding.serverNameText.text = server.displayName
        holder.binding.serverHostText.text = buildString {
            append(flagFor(server.countryCode.orEmpty()))
            append(server.country)
            val ip = server.ipAddress
            if (!ip.isNullOrBlank()) {
                append(" · ")
                append(ip)
            }
        }

        val metrics = mutableListOf<String>()
        server.pingMillis?.let { metrics += context.getString(R.string.server_ping_format, it.toString()) }
        server.speedMbps?.let {
            metrics += context.getString(
                R.string.server_speed_format,
                String.format(Locale.getDefault(), "%.2f", it)
            )
        }
        server.vpnSessions?.let {
            metrics += context.getString(R.string.server_sessions_format, it.toString())
        }
        server.protocol?.let { metrics += it }

        holder.binding.serverMetricsText.text =
            if (metrics.isEmpty()) context.getString(R.string.server_not_published)
            else metrics.joinToString(" · ")

        // Config availability is derived only from what is published for this
        // server; nothing is fetched, decoded further or invented.
        val configStatus = OpenvpnConfigPreparer.prepare(server.openvpnConfigBase64)
        holder.binding.serverConfigText.text = context.getString(
            if (configStatus.status is ConfigPreparationStatus.Available) {
                R.string.server_config_available
            } else {
                R.string.server_config_unavailable
            }
        )

        // The quality estimate is precomputed in the view model; binding only
        // displays it and never recalculates the score.
        val qualityScore = scored.qualityScore
        if (qualityScore != null) {
            holder.binding.serverQualityText.visibility = View.VISIBLE
            holder.binding.serverQualityText.text =
                context.getString(R.string.server_quality_format, qualityScore)
        } else {
            holder.binding.serverQualityText.visibility = View.GONE
        }

        holder.binding.root.setOnClickListener { onServerClick(server) }
    }

    /**
     * Regional-indicator flag for a 2-letter ISO code, or nothing when the
     * published country is not a valid code (no emoji is invented).
     */
    private fun flagFor(countryCode: String): String {
        if (!countryCode.matches(Regex("^[A-Z]{2}$"))) return ""
        val base = 0x1F1E6 - 'A'.code
        return String(Character.toChars(base + countryCode[0].code)) +
            String(Character.toChars(base + countryCode[1].code))
    }

    class ServerViewHolder(val binding: ItemVpnServerBinding) : RecyclerView.ViewHolder(binding.root)
}