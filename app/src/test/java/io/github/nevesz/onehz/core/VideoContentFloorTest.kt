package io.github.nevesz.onehz.core

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoContentFloorTest {

    @Test
    fun `uses a lower common rate when the panel supports it`() {
        assertEquals(24, VideoContentFloor.choose(30, listOf(10, 24, 30, 48, 60, 120)))
        assertEquals(30, VideoContentFloor.choose(60, listOf(10, 30, 60, 120)))
    }

    @Test
    fun `keeps the configured rate when no lower common rate is available`() {
        assertEquals(60, VideoContentFloor.choose(60, listOf(60, 120)))
        assertEquals(30, VideoContentFloor.choose(30, listOf(30, 60)))
    }

    @Test
    fun `never raises the floor above the configured minimum`() {
        assertEquals(24, VideoContentFloor.choose(24, listOf(10, 24, 48, 120)))
    }
}
