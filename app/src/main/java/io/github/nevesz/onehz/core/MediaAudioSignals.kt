package io.github.nevesz.onehz.core

/**
 * Usage values copied from [android.media.AudioAttributes] so this stays a pure Kotlin helper
 * that unit tests can exercise without Android stubs. The values are part of the public
 * platform contract and do not change.
 */
object MediaAudioSignals {

    const val USAGE_UNKNOWN = 0
    const val USAGE_MEDIA = 1
    const val USAGE_GAME = 14

    private val MEDIA_USAGES = setOf(USAGE_UNKNOWN, USAGE_MEDIA, USAGE_GAME)

    fun isMediaUsage(usage: Int): Boolean = usage in MEDIA_USAGES

    /**
     * Returns true when at least one active playback configuration uses a media usage.
     * The platform anonymizes [android.media.AudioPlaybackConfiguration] for normal apps
     * (clearing UID/PID) but keeps the usage and content type, so this filter works without
     * any extra permission.
     */
    fun hasActiveMedia(usages: Iterable<Int>): Boolean = usages.any(::isMediaUsage)
}
