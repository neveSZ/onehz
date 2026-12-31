package io.github.nevesz.onehz.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AospRouteTest {

    @Test
    fun `display director dump verifies the route`() {
        AospRoute.evaluate(
            "mSupportedRefreshRates=[60.0, 120.0]\nmDefaultPeakRefreshRate=120.0"
        )
        assertTrue(AospRoute.verified)
        assertEquals("AOSP DisplayModeDirector", AospRoute.detail)
        AospRoute.reset()
    }

    @Test
    fun `android 12 to 15 display director dump verifies the route`() {
        AospRoute.evaluate(
            "  mSupportedModesByDisplay:\n" +
                "    0 -> [Mode{60.0}]\n" +
                "  mDefaultModeByDisplay:\n" +
                "  SettingsObserver\n" +
                "    mDefaultRefreshRate: 60.0\n" +
                "    mDefaultPeakRefreshRate: 120.0\n"
        )
        assertTrue(AospRoute.verified)
        assertEquals("AOSP DisplayModeDirector", AospRoute.detail)
        AospRoute.reset()
    }

    @Test
    fun `partial or empty dump does not verify the route`() {
        AospRoute.evaluate("mSupportedRefreshRates=[60.0, 120.0]")
        assertFalse(AospRoute.verified)
        AospRoute.evaluate("mSupportedModesByDisplay:\n  mDefaultModeByDisplay:")
        assertFalse(AospRoute.verified)
        AospRoute.evaluate("mDefaultPeakRefreshRate=120.0")
        assertFalse(AospRoute.verified)
        AospRoute.evaluate(null)
        assertFalse(AospRoute.verified)
        AospRoute.reset()
    }
}
