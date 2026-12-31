package com.freevpn.data

import com.freevpn.data.model.VpnServer
import kotlin.math.roundToInt

/**
 * Estimates how promising a published server looks from its published figures.
 *
 * The result is an **estimate built only from the numbers the source publishes**
 * (ping, speed, uptime, concurrent sessions). It is not a connectivity test:
 * a high score does not mean the server is reachable, online or verified, and
 * no real-time measurement is performed anywhere in this evaluator.
 *
 * ## Scoring formula
 *
 * Each published metric is normalised to 0..1 and combined with fixed weights:
 *
 * | Metric   | Weight | Normalisation (clamped so outliers cannot dominate)          |
 * |----------|--------|---------------------------------------------------------------|
 * | Ping     | 35     | 1 - min(pingMs, 500) / 500  (0 ms -> 1, >=500 ms -> 0)        |
 * | Speed    | 30     | min(speedMbps, 100) / 100           (>=100 Mbps -> 1)         |
 * | Uptime   | 25     | min(uptimeMs, 30 days) / 30 days    (>=30 days -> 1)          |
 * | Sessions | 10     | 1 - min(sessions, 100) / 100       (>=100 sessions -> 0)      |
 *
 * score = round( 100 * sum(weight_i * normalised_i) / sum(weight_i over
 * available metrics ) ), clamped to 0..100.
 *
 * Rules honoured:
 *  - A missing metric contributes neither a zero nor a penalty: the weights of
 *    the metrics that ARE published are renormalised across those metrics only.
 *  - Clamped normalisation keeps extreme outliers (e.g. a 100 000 ms ping) from
 *    dominating the score.
 *  - Nothing is invented: when no metric is published at all there is no basis
 *    for an estimate, so [score] returns null instead of a fabricated number.
 */
object ServerQualityEvaluator {
    /** Relative importance of each published metric; the weights sum to 100. */
    const val PING_WEIGHT = 35
    const val SPEED_WEIGHT = 30
    const val UPTIME_WEIGHT = 25
    const val SESSIONS_WEIGHT = 10

    /** Normalisation bounds; values at or beyond these bounds saturate. */
    const val PING_FULL_SCALE_MILLIS = 500
    const val SPEED_FULL_SCALE_MBPS = 100.0
    const val UPTIME_FULL_SCALE_MILLIS = 2_592_000_000L // 30 days in milliseconds.
    const val SESSIONS_FULL_SCALE = 100

    /**
     * Estimated quality of [server] as 0..100, or null when the source publishes
     * no usable metric for it (no estimate is invented in that case).
     */
    fun score(server: VpnServer): Int? {
        var weightedSum = 0.0
        var availableWeight = 0.0

        server.pingMillis?.let { ping ->
            weightedSum += PING_WEIGHT * normalisedPing(ping)
            availableWeight += PING_WEIGHT
        }
        server.speedMbps?.let { speed ->
            weightedSum += SPEED_WEIGHT * normalisedSpeed(speed)
            availableWeight += SPEED_WEIGHT
        }
        server.uptimeMillis?.let { uptime ->
            weightedSum += UPTIME_WEIGHT * normalisedUptime(uptime)
            availableWeight += UPTIME_WEIGHT
        }
        server.vpnSessions?.let { sessions ->
            weightedSum += SESSIONS_WEIGHT * normalisedSessions(sessions)
            availableWeight += SESSIONS_WEIGHT
        }

        if (availableWeight == 0.0) return null

        val percentage = weightedSum / availableWeight * 100.0
        return percentage.roundToInt().coerceIn(0, 100)
    }

    /** Lower ping is better; 0 ms -> 1.0, anything >= [PING_FULL_SCALE_MILLIS] -> 0.0. */
    private fun normalisedPing(pingMillis: Int): Double {
        val clamped = pingMillis.coerceIn(0, PING_FULL_SCALE_MILLIS)
        return 1.0 - clamped.toDouble() / PING_FULL_SCALE_MILLIS
    }

    /** Higher speed is better; >= [SPEED_FULL_SCALE_MBPS] -> 1.0, negatives clamp to 0. */
    private fun normalisedSpeed(speedMbps: Double): Double {
        val clamped = speedMbps.coerceIn(0.0, SPEED_FULL_SCALE_MBPS)
        return clamped / SPEED_FULL_SCALE_MBPS
    }

    /** Longer uptime is better; >= [UPTIME_FULL_SCALE_MILLIS] -> 1.0. */
    private fun normalisedUptime(uptimeMillis: Long): Double {
        val clamped = uptimeMillis.coerceIn(0L, UPTIME_FULL_SCALE_MILLIS)
        return clamped.toDouble() / UPTIME_FULL_SCALE_MILLIS
    }

    /** Fewer concurrent sessions is better; >= [SESSIONS_FULL_SCALE] -> 0.0. */
    private fun normalisedSessions(sessions: Int): Double {
        val clamped = sessions.coerceIn(0, SESSIONS_FULL_SCALE)
        return 1.0 - clamped.toDouble() / SESSIONS_FULL_SCALE
    }
}