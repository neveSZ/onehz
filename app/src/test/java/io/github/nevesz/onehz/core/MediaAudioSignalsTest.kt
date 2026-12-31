package io.github.nevesz.onehz.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaAudioSignalsTest {

    @Test
    fun mediaUsagesCountAsPlayback() {
        assertTrue(MediaAudioSignals.hasActiveMedia(listOf(MediaAudioSignals.USAGE_MEDIA)))
        assertTrue(MediaAudioSignals.hasActiveMedia(listOf(MediaAudioSignals.USAGE_GAME)))
        assertTrue(MediaAudioSignals.hasActiveMedia(listOf(MediaAudioSignals.USAGE_UNKNOWN)))
    }

    @Test
    fun nonMediaUsagesDoNotTrigger() {
        assertFalse(MediaAudioSignals.hasActiveMedia(listOf(2)))   // USAGE_VOICE_COMMUNICATION
        assertFalse(MediaAudioSignals.hasActiveMedia(listOf(4)))   // USAGE_ALARM
        assertFalse(MediaAudioSignals.hasActiveMedia(listOf(13)))  // USAGE_ASSISTANCE_SONIFICATION
        assertFalse(MediaAudioSignals.hasActiveMedia(listOf(21)))  // USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
    }

    @Test
    fun emptyListIsSilent() {
        assertFalse(MediaAudioSignals.hasActiveMedia(emptyList()))
    }

    @Test
    fun mixedPlayersTriggerOnlyWithMedia() {
        assertTrue(MediaAudioSignals.hasActiveMedia(listOf(4, 13, MediaAudioSignals.USAGE_MEDIA)))
        assertFalse(MediaAudioSignals.hasActiveMedia(listOf(2, 4, 13)))
    }
}
