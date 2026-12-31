package io.github.nevesz.onehz.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalGuardTest {

    @Test
    fun `moderate threshold enters at moderate and exits at none`() {
        assertFalse(ThermalGuard.update(ThermalGuard.STATUS_LIGHT, ThermalGuard.STATUS_MODERATE, false))
        assertTrue(ThermalGuard.update(ThermalGuard.STATUS_MODERATE, ThermalGuard.STATUS_MODERATE, false))
        assertTrue(ThermalGuard.update(ThermalGuard.STATUS_LIGHT, ThermalGuard.STATUS_MODERATE, true))
        assertFalse(ThermalGuard.update(ThermalGuard.STATUS_NONE, ThermalGuard.STATUS_MODERATE, true))
    }

    @Test
    fun `severe threshold holds through moderate and exits at light`() {
        assertFalse(ThermalGuard.update(ThermalGuard.STATUS_MODERATE, ThermalGuard.STATUS_SEVERE, false))
        assertTrue(ThermalGuard.update(ThermalGuard.STATUS_SEVERE, ThermalGuard.STATUS_SEVERE, false))
        assertTrue(ThermalGuard.update(ThermalGuard.STATUS_MODERATE, ThermalGuard.STATUS_SEVERE, true))
        assertFalse(ThermalGuard.update(ThermalGuard.STATUS_LIGHT, ThermalGuard.STATUS_SEVERE, true))
    }

    @Test
    fun `light threshold has no extra hold level`() {
        assertTrue(ThermalGuard.update(ThermalGuard.STATUS_LIGHT, ThermalGuard.STATUS_LIGHT, false))
        assertFalse(ThermalGuard.update(ThermalGuard.STATUS_NONE, ThermalGuard.STATUS_LIGHT, true))
    }

    @Test
    fun `invalid status keeps the previous state`() {
        assertTrue(ThermalGuard.update(-1, ThermalGuard.STATUS_MODERATE, true))
        assertFalse(ThermalGuard.update(99, ThermalGuard.STATUS_MODERATE, false))
    }

    @Test
    fun `threshold clamps to the supported range`() {
        assertFalse(ThermalGuard.update(ThermalGuard.STATUS_LIGHT, 99, false))
        assertTrue(ThermalGuard.update(ThermalGuard.STATUS_CRITICAL, 99, false))
        assertTrue(ThermalGuard.update(ThermalGuard.STATUS_LIGHT, 0, false))
        assertFalse(ThermalGuard.update(ThermalGuard.STATUS_NONE, 0, false))
    }
}
