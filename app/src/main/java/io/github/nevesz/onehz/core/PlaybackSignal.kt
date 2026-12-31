package io.github.nevesz.onehz.core

/** Identity of one privileged media playback signal. */
data class PlaybackKey(val uid: Int, val usage: Int, val contentType: Int)

/**
 * Pure diff used by the privileged playback monitor: only started and stopped keys are
 * forwarded, so the app never sees repeated snapshots for unchanged players.
 */
object PlaybackSignals {

    data class Diff(val started: Set<PlaybackKey>, val stopped: Set<PlaybackKey>)

    fun diff(previous: Set<PlaybackKey>, current: Set<PlaybackKey>): Diff =
        Diff(current - previous, previous - current)
}
