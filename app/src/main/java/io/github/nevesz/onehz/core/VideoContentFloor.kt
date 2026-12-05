package io.github.nevesz.onehz.core

import io.github.nevesz.onehz.core.profile.ProfileDefaults

/**
 * Chooses the refresh-rate floor used when video content matching is enabled.
 *
 * The configured video minimum remains the fallback. When the panel can express a lower common
 * video rate, Android is allowed to select a multiple of the content rate instead of forcing a
 * higher fixed rate that produces judder.
 */
object VideoContentFloor {

    private val COMMON_VIDEO_RATES = listOf(24, 30, 48, 60)

    fun choose(minHz: Int, supportedRates: List<Int>): Int {
        val supported = ProfileDefaults.normalizedRates(supportedRates)
        return COMMON_VIDEO_RATES
            .filter { it <= minHz && it in supported }
            .minOrNull()
            ?: minHz
    }
}
