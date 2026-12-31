package com.freevpn.data.model

/**
 * A published server paired with its precomputed quality estimate.
 *
 * The score is calculated once when the displayed collection is built, so the
 * RecyclerView never recalculates it while binding rows. [qualityScore] is an
 * estimate from published figures only (see ServerQualityEvaluator); null means
 * the source published no metric to base an estimate on.
 */
data class ScoredServer(
    val server: VpnServer,
    val qualityScore: Int?,
)