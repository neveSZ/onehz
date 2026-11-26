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
    fun `partial or empty dump does not verify the route`() {
        AospRoute.evaluate("mSupportedRefreshRates=[60.0, 120.0]")
        assertFalse(AospRoute.verified)
        AospRoute.evaluate(null)
        assertFalse(AospRoute.verified)
        AospRoute.reset()
    }
}
