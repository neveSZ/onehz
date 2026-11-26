package io.github.nevesz.onehz.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class AppUsageAccumulatorTest {

    private fun at(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test
    fun `foreground transitions split time per package`() {
        val accumulator = AppUsageAccumulator()
        val start = at(10, 0)
        accumulator.note(start, "com.example.a")
        accumulator.note(start + 10 * 60_000L, "com.example.b")
        accumulator.flushTo(start + 15 * 60_000L)

        val summary = accumulator.summary(start + 15 * 60_000L, 1).associate { it.packageName to it.durationMs }

        assertEquals(10 * 60_000L, summary["com.example.a"])
        assertEquals(5 * 60_000L, summary["com.example.b"])
    }

    @Test
    fun `round trip preserves attribution`() {
        val original = AppUsageAccumulator()
        val start = at(9, 0)
        original.note(start, "com.example.a")
        original.note(start + 5 * 60_000L, null)
        original.flushTo(start + 8 * 60_000L)

        val restored = AppUsageAccumulator()
        restored.decode(original.encode())

        assertEquals(original.summary(start + 8 * 60_000L, 1), restored.summary(start + 8 * 60_000L, 1))
    }
}
