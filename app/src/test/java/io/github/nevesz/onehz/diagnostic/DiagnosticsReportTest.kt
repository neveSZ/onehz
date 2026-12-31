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

    @Test
    fun `report includes the thermal status`() {
        try {
            Diagnostics.thermalStatus.value = 3
            assertTrue(Diagnostics.report().contains("Thermal status: 3"))
        } finally {
            Diagnostics.thermalStatus.value = 0
        }
    }

    @Test
    fun `ring buffer keeps logs for report and syncEntries without copying when unobserved`() {
        try {
            Diagnostics.clear()
            Diagnostics.log("perf", "first event")
            Diagnostics.log("perf", "second event")

            // Without subscribers, entries stays empty until synced, while report reads the ring buffer.
            assertTrue(Diagnostics.entries.value.isEmpty())
            val report = Diagnostics.report()
            assertTrue(report.contains("[perf] second event"))
            assertTrue(report.contains("[perf] first event"))

            Diagnostics.syncEntries()
            assertTrue(Diagnostics.entries.value.size == 2)
            assertTrue(Diagnostics.entries.value.first().message == "second event")
        } finally {
            Diagnostics.clear()
        }
    }
}
