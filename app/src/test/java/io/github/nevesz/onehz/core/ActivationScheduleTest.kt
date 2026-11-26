package io.github.nevesz.onehz.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class ActivationScheduleTest {

    private fun at(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun minutes(ms: Long?): Int? = ms?.let { (it / 60_000L).toInt() }

    @Test
    fun `no window means no timer`() {
        assertNull(ActivationSchedule.nextBoundaryMs(ActivationRules(), at(10, 0)))
        assertNull(
            ActivationSchedule.nextBoundaryMs(
                ActivationRules(
                    windowEnabled = true,
                    windowStartMinute = 600,
                    windowEndMinute = 600,
                    windowProfileId = "p"
                ),
                at(10, 0)
            )
        )
    }

    @Test
    fun `simple window schedules its next start or end`() {
        val rules = ActivationRules(
            windowEnabled = true,
            windowStartMinute = 8 * 60,
            windowEndMinute = 16 * 60,
            windowProfileId = "p"
        )
        assertEquals(460, minutes(ActivationSchedule.nextBoundaryMs(rules, at(8, 20))))
        assertEquals(920, minutes(ActivationSchedule.nextBoundaryMs(rules, at(16, 40))))
    }

    @Test
    fun `cross midnight window schedules next boundary on both sides`() {
        val rules = ActivationRules(
            windowEnabled = true,
            windowStartMinute = 23 * 60,
            windowEndMinute = 7 * 60,
            windowProfileId = "p"
        )
        assertEquals(320, minutes(ActivationSchedule.nextBoundaryMs(rules, at(1, 40))))
        assertEquals(460, minutes(ActivationSchedule.nextBoundaryMs(rules, at(23, 20))))
        assertEquals(780, minutes(ActivationSchedule.nextBoundaryMs(rules, at(10, 0))))
    }
}
