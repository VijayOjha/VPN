package com.freevpn.data

/** Ordering applied to the displayed server collection. */
enum class ServerSortOrder {
    /** Highest estimated quality first (servers without any published metric last). */
    RECOMMENDED,

    /** Smallest published ping first; servers without ping last. */
    LOWEST_PING,

    /** Largest published speed first; servers without speed last. */
    HIGHEST_SPEED,

    /** Longest published uptime first; servers without uptime last. */
    HIGHEST_UPTIME,

    /** Country name, alphabetical; servers without a country name last. */
    COUNTRY_NAME,
}