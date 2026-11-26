package io.github.nevesz.onehz.core

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayModeSampleTest {

    @Test
    fun `same mode id and rate are deduplicated`() {
        assertEquals(DisplayModeSample(7, 120), DisplayModeSample(7, 120))
    }

    @Test
    fun `different mode id or rate is a new sample`() {
        assertNotEquals(DisplayModeSample(7, 120), DisplayModeSample(8, 120))
        assertNotEquals(DisplayModeSample(7, 120), DisplayModeSample(7, 60))
    }

    @Test
    fun `empty sample is a valid initial state`() {
        assertNotEquals(DisplayModeSample.EMPTY, DisplayModeSample(-1, 60))
        assertEquals(DisplayModeSample.EMPTY, DisplayModeSample(-1, 0))
    }
}
