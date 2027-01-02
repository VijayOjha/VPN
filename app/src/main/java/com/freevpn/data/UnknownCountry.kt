package com.freevpn.data

/**
 * The shared "no known country" case.
 *
 * [VpnServerParser] normalizes a server published without a country to
 * [LABEL], and a server can also arrive with a blank country. Both mean the
 * server carries no known country, so grouping pins those sections last and
 * the country filter never offers the sentinel as a country choice.
 */
object UnknownCountry {
    /** The label the parser assigns to servers published without a country. */
    const val LABEL = "Unknown"

    /** True when [country] carries no known country: null, blank, or the
     *  sentinel in any case variant. A real published country is never unknown. */
    fun isUnknown(country: String?): Boolean {
        val trimmed = country?.trim().orEmpty()
        return trimmed.isEmpty() || trimmed.equals(LABEL, ignoreCase = true)
    }
}