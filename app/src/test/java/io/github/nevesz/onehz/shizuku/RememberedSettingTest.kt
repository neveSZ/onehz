package io.github.nevesz.onehz.shizuku

import java.util.concurrent.ConcurrentHashMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RememberedSettingTest {

    @Test
    fun absentValuesAreStoredAsEmptyAndRestoreByDeleting() {
        for (raw in listOf(null, "", "null")) {
            val stored = RememberedSetting.stored(raw)
            assertEquals("", stored)
            assertTrue(RememberedSetting.deleteOnRestore(stored))
        }
    }

    @Test
    fun presentValuesAreKeptVerbatimAndRestoreByRewriting() {
        for (raw in listOf("0", "2", "120.0", "10")) {
            val stored = RememberedSetting.stored(raw)
            assertEquals(raw, stored)
            assertFalse(RememberedSetting.deleteOnRestore(stored))
        }
    }

    @Test
    fun storingAnAbsentValueNeverThrowsIntoAConcurrentHashMap() {
        // Regression: absent keys used to store null here and threw NPE.
        val capture = ConcurrentHashMap<String, String>()
        capture.putIfAbsent("system/peak_refresh_rate", RememberedSetting.stored("null"))
        capture.putIfAbsent("system/min_refresh_rate", RememberedSetting.stored(""))
        capture.putIfAbsent("secure/refresh_rate_mode", RememberedSetting.stored("2"))

        assertEquals("", capture["system/peak_refresh_rate"])
        assertEquals("", capture["system/min_refresh_rate"])
        assertEquals("2", capture["secure/refresh_rate_mode"])

        // First capture wins, matching the UserService remember-once semantics.
        capture.putIfAbsent("secure/refresh_rate_mode", RememberedSetting.stored("1"))
        assertEquals("2", capture["secure/refresh_rate_mode"])
    }
}
