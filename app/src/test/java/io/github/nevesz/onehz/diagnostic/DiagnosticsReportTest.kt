package io.github.nevesz.onehz.diagnostic

import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsReportTest {

    @Test
    fun `report separates requested applied and observed rates`() {
        try {
            Diagnostics.requestedHz.value = 120
            Diagnostics.appliedHz.value = 60
            Diagnostics.observedHz.value = 30
            Diagnostics.writeStatus.value = "failed"

            val report = Diagnostics.report()

            assertTrue(report.contains("Requested rate: 120 Hz"))
            assertTrue(report.contains("Applied rate: 60 Hz"))
            assertTrue(report.contains("Observed rate: 30 Hz"))
            assertTrue(report.contains("Write status: failed"))
        } finally {
            Diagnostics.requestedHz.value = 0
            Diagnostics.appliedHz.value = 0
            Diagnostics.observedHz.value = 0
            Diagnostics.writeStatus.value = "—"
        }
    }
}
