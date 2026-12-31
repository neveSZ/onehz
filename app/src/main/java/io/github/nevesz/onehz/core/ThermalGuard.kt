package io.github.nevesz.onehz.core

/**
 * Pure hysteresis for the thermal activation rule. The Android thermal API reports a
 * throttling level (NONE..SHUTDOWN), not a temperature in degrees, so thresholds are levels.
 *
 * Entry happens at [threshold]; when active, the rule only releases after the level drops by
 * one step (or to NONE for the LIGHT threshold). Invalid readings keep the previous state.
 */
object ThermalGuard {

    const val STATUS_NONE = 0
    const val STATUS_LIGHT = 1
    const val STATUS_MODERATE = 2
    const val STATUS_SEVERE = 3
    const val STATUS_CRITICAL = 4
    const val STATUS_EMERGENCY = 5
    const val STATUS_SHUTDOWN = 6

    const val DEFAULT_THRESHOLD = STATUS_MODERATE
    const val MIN_THRESHOLD = STATUS_LIGHT
    const val MAX_THRESHOLD = STATUS_CRITICAL

    fun isValidStatus(status: Int): Boolean = status in STATUS_NONE..STATUS_SHUTDOWN

    fun clampThreshold(threshold: Int): Int = threshold.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)

    fun update(status: Int, threshold: Int, wasActive: Boolean): Boolean {
        if (!isValidStatus(status)) return wasActive
        val target = clampThreshold(threshold)
        if (!wasActive) return status >= target
        val hold = if (target <= MIN_THRESHOLD) target else target - 1
        return status >= hold
    }
}
