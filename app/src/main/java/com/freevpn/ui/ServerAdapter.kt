package com.freevpn.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.freevpn.R
import com.freevpn.data.model.ScoredServer
import com.freevpn.data.model.VpnServer
import com.freevpn.databinding.ItemNativeAdBinding
import com.freevpn.databinding.ItemServerHeaderBinding
import com.freevpn.databinding.ItemVpnServerBinding
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView
import java.util.Locale

/**
 * Renders the published server list as contiguous country sections: a header row
 * per country, then that country's servers ranked by the chosen order. Header
 * rows are presentation only and are never selectable. Every value shown comes
 * from the published record; missing values are never invented.
 */
class ServerAdapter(
    private val onServerClick: (VpnServer) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var servers: List<ScoredServer> = emptyList()
    /** Loaded native ad appended as the final row; null until the ad loads. */
    private var nativeAd: NativeAd? = null
    /** The NativeAdView the current native ad is registered to. Binding stays
     *  idempotent so a rebind never re-registers the same NativeAd (flicker). */
    private var registeredNativeView: NativeAdView? = null

    fun submit(newServers: List<ScoredServer>) {
        // A structurally identical list needs no rebind. Status ticks and other
        // re-emissions that leave the displayed servers unchanged are skipped,
        // so the native row is never touched and won't flicker or disappear.
        if (newServers == servers) return
        servers = newServers
        notifyDataSetChanged()
    }

    /** Sets the native ad shown as the final list row; passing null hides it.
     *  Passing the instance already bound is a no-op, so repeated calls don't
     *  rebind (and flicker) the native row. */
    fun setNativeAd(ad: NativeAd?) {
        if (ad == nativeAd) return
        nativeAd = ad
        registeredNativeView = null
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = servers.size + if (nativeAd != null) 1 else 0

    /** A header opens a country section; servers fill the section below it.
     *  The native ad, when loaded, is the final row. */
    override fun getItemViewType(position: Int): Int {
        if (nativeAd != null && position == itemCount - 1) return TYPE_NATIVE
        return if (isHeader(position)) TYPE_HEADER else TYPE_SERVER
    }

    private fun isHeader(position: Int): Boolean {
        if (position == 0) return servers.isNotEmpty()
        return sectionKey(servers[position]) != sectionKey(servers[position - 1])
    }

    /** Matches the grouping key used by ServerGrouper (trimmed, case-insensitive). */
    private fun sectionKey(scored: ScoredServer): String = scored.server.country.trim().lowercase()

    private fun sectionSize(position: Int): Int {
        val key = sectionKey(servers[position])
        return servers.count { sectionKey(it) == key }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderViewHolder(ItemServerHeaderBinding.inflate(inflater, parent, false))
            TYPE_NATIVE -> NativeAdViewHolder(ItemNativeAdBinding.inflate(inflater, parent, false))
            else -> ServerViewHolder(ItemVpnServerBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is HeaderViewHolder -> bindHeader(holder, servers[position], position)
            is ServerViewHolder -> bindServer(holder, servers[position])
            is NativeAdViewHolder -> bindNativeAd(holder)
        }
    }

    private fun bindHeader(holder: HeaderViewHolder, scored: ScoredServer, position: Int) {
        val context = holder.binding.root.context
        val country = scored.server.country.trim()
        val label = if (country.isEmpty()) context.getString(R.string.server_country_unknown) else country
        val flag = flagFor(scored.server.countryCode.orEmpty())
        holder.binding.groupCountryText.text = if (flag.isEmpty()) label else "$flag $label"
        holder.binding.groupCountText.text =
            context.getString(R.string.server_list_count, sectionSize(position))
    }
    /**
     * Compact row: flag + name on the top line, then one meta line with the
     * published ping and published speed only. Country, IP, quality estimate
     * and config availability were dropped as clutter (the country is already
     * shown by the section header); nothing is invented for missing values.
     */
    private fun bindServer(holder: ServerViewHolder, scored: ScoredServer) {
        val server = scored.server
        val context = holder.binding.root.context

        val flag = flagFor(server.countryCode.orEmpty())
        holder.binding.serverFlagText.text = flag
        holder.binding.serverFlagText.visibility = if (flag.isEmpty()) View.GONE else View.VISIBLE

        holder.binding.serverNameText.text = server.displayName

        val meta = mutableListOf<String>()
        server.pingMillis?.let { meta += context.getString(R.string.server_ping_format, it.toString()) }
        server.speedMbps?.let {
            meta += context.getString(R.string.server_speed_format, String.format(Locale.getDefault(), "%.2f", it))
        }
        holder.binding.serverMetaText.text = meta.joinToString(" · ")

        holder.binding.root.setOnClickListener { onServerClick(server) }
    }

    /**
     * Populates the native ad card from the loaded NativeAd and registers the
     * whole card for interaction. Every asset is read from the ad; absent
     * assets hide their view rather than inventing a placeholder.
     */
    private fun bindNativeAd(holder: NativeAdViewHolder) {
        val ad = nativeAd ?: return
        val binding = holder.binding
        val nativeAdView = binding.root as NativeAdView

        // Idempotent binding: when this view already hosts the current native
        // ad, skip re-associating assets and re-registering. Re-registering the
        // same NativeAd on a rebind is what makes the card flicker or vanish.
        if (registeredNativeView === nativeAdView) return

        binding.adHeadline.text = ad.headline.orEmpty()
        binding.adHeadline.visibility = if (ad.headline.isNullOrBlank()) View.GONE else View.VISIBLE
        binding.adBody.text = ad.body.orEmpty()
        binding.adBody.visibility = if (ad.body.isNullOrBlank()) View.GONE else View.VISIBLE
        binding.adAdvertiser.text = ad.advertiser.orEmpty()
        binding.adAdvertiser.visibility = if (ad.advertiser.isNullOrBlank()) View.GONE else View.VISIBLE
        binding.adCallToAction.text = ad.callToAction.orEmpty()
        binding.adCallToAction.visibility =
            if (ad.callToAction.isNullOrBlank()) View.GONE else View.VISIBLE
        binding.adAppIcon.setImageDrawable(ad.icon?.drawable)
        binding.adAppIcon.visibility = if (ad.icon == null) View.GONE else View.VISIBLE
        // NativeAd.getStarRating() returns Double in 23.6.0; RatingBar needs Float.
        val rating = ad.starRating?.toFloat()
        binding.adStars.rating = rating ?: 0f
        binding.adStars.visibility = if (rating == null || rating <= 0f) View.GONE else View.VISIBLE
        if (ad.mediaContent != null) {
            binding.adMedia.setMediaContent(ad.mediaContent)
            binding.adMedia.visibility = View.VISIBLE
        } else {
            binding.adMedia.visibility = View.GONE
        }

        // play-services-ads 23.6.0 removed registerViewForInteraction; the
        // NativeAdView is registered for interaction via setNativeAd. The asset
        // views are associated first so the whole card is clickable.
        nativeAdView.setHeadlineView(binding.adHeadline)
        nativeAdView.setBodyView(binding.adBody)
        nativeAdView.setIconView(binding.adAppIcon)
        nativeAdView.setStarRatingView(binding.adStars)
        nativeAdView.setMediaView(binding.adMedia)
        nativeAdView.setCallToActionView(binding.adCallToAction)
        nativeAdView.setAdvertiserView(binding.adAdvertiser)
        nativeAdView.setNativeAd(ad)
        registeredNativeView = nativeAdView
    }

    /** Regional flag emoji for a two-letter country code, empty when absent. */
    private fun flagFor(countryCode: String): String {
        if (!countryCode.matches(Regex("^[A-Z]{2}$"))) return ""
        val base = 0x1F1E6 - 'A'.code
        return String(Character.toChars(base + countryCode[0].code)) +
            String(Character.toChars(base + countryCode[1].code))
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_SERVER = 1
        private const val TYPE_NATIVE = 2
    }

    /** Country section header: flag + country name and the section's server count. */
    class HeaderViewHolder(val binding: ItemServerHeaderBinding) :
        RecyclerView.ViewHolder(binding.root)

    /** One published server row; every value comes from the published record. */
    class ServerViewHolder(val binding: ItemVpnServerBinding) :
        RecyclerView.ViewHolder(binding.root)

    /** Native ad card rendered as the final row inside the server list. */
    class NativeAdViewHolder(val binding: ItemNativeAdBinding) :
        RecyclerView.ViewHolder(binding.root)
}