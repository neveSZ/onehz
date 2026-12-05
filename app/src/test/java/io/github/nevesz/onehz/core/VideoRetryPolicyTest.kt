package io.github.nevesz.onehz.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRetryPolicyTest {

    @Test
    fun `retry is allowed only with active playback audio`() {
        assertTrue(VideoRetryPolicy.shouldSchedule(audioActive = true, attempts = 0))
        assertFalse(VideoRetryPolicy.shouldSchedule(audioActive = false, attempts = 0))
    }

    @Test
    fun `retry is capped`() {
        assertTrue(VideoRetryPolicy.shouldSchedule(audioActive = true, attempts = 1))
        assertFalse(VideoRetryPolicy.shouldSchedule(audioActive = true, attempts = 2))
        assertFalse(VideoRetryPolicy.shouldSchedule(audioActive = true, attempts = 3))
    }
}
