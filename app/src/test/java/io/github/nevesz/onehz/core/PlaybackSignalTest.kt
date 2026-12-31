package io.github.nevesz.onehz.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSignalTest {

    private val media = PlaybackKey(uid = 10_123, usage = MediaAudioSignals.USAGE_MEDIA, contentType = 3)
    private val game = PlaybackKey(uid = 10_123, usage = MediaAudioSignals.USAGE_GAME, contentType = 4)
    private val other = PlaybackKey(uid = 10_200, usage = MediaAudioSignals.USAGE_MEDIA, contentType = 1)

    @Test
    fun unchangedSnapshotsProduceNoSignals() {
        val previous = setOf(media, other)
        val diff = PlaybackSignals.diff(previous, previous)
        assertTrue(diff.started.isEmpty())
        assertTrue(diff.stopped.isEmpty())
    }

    @Test
    fun newPlayerReportsStarted() {
        val diff = PlaybackSignals.diff(emptySet(), setOf(media))
        assertEquals(setOf(media), diff.started)
        assertTrue(diff.stopped.isEmpty())
    }

    @Test
    fun removedPlayerReportsStopped() {
        val diff = PlaybackSignals.diff(setOf(media, other), setOf(other))
        assertTrue(diff.started.isEmpty())
        assertEquals(setOf(media), diff.stopped)
    }

    @Test
    fun uidChangeIsStopAndStart() {
        val diff = PlaybackSignals.diff(setOf(media), setOf(other))
        assertEquals(setOf(other), diff.started)
        assertEquals(setOf(media), diff.stopped)
    }

    @Test
    fun contentTypeChangeIsANewKey() {
        val movie = media.copy(contentType = 1)
        val diff = PlaybackSignals.diff(setOf(media), setOf(movie))
        assertEquals(setOf(movie), diff.started)
        assertEquals(setOf(media), diff.stopped)
    }

    @Test
    fun switchingUsageIsANewKey() {
        val diff = PlaybackSignals.diff(setOf(media), setOf(game))
        assertEquals(setOf(game), diff.started)
        assertEquals(setOf(media), diff.stopped)
    }
}
