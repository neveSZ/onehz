package io.github.nevesz.onehz.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskManagerForegroundResolverTest {

    @Test
    fun `extractSnapshot separates focused fullscreen app and pinned PiP window`() {
        val entries = listOf(
            TaskManagerForegroundResolver.TaskEntry(
                packageName = "com.google.android.youtube",
                displayId = 0,
                userId = 0,
                windowingMode = TaskManagerForegroundResolver.WINDOWING_MODE_PINNED,
                visible = true,
                focused = false
            ),
            TaskManagerForegroundResolver.TaskEntry(
                packageName = "com.android.systemui",
                displayId = 0,
                userId = 0,
                windowingMode = 1,
                visible = true,
                focused = true
            ),
            TaskManagerForegroundResolver.TaskEntry(
                packageName = "com.whatsapp",
                displayId = 0,
                userId = 0,
                windowingMode = 1,
                visible = true,
                focused = true
            )
        )

        val snapshot = TaskManagerForegroundResolver.extractSnapshot(entries)
        assertEquals("com.whatsapp", snapshot.topPackage)
        assertEquals("com.google.android.youtube", snapshot.pipPackage)
    }

    @Test
    fun `extractSnapshot ignores secondary display and invisible pinned tasks`() {
        val entries = listOf(
            TaskManagerForegroundResolver.TaskEntry(
                packageName = "com.example.secondary",
                displayId = 1,
                userId = 0,
                windowingMode = 1,
                visible = true,
                focused = true
            ),
            TaskManagerForegroundResolver.TaskEntry(
                packageName = "com.example.hiddenpip",
                displayId = 0,
                userId = 0,
                windowingMode = TaskManagerForegroundResolver.WINDOWING_MODE_PINNED,
                visible = false,
                focused = false
            ),
            TaskManagerForegroundResolver.TaskEntry(
                packageName = "com.example.browser",
                displayId = 0,
                userId = 0,
                windowingMode = 1,
                visible = true,
                focused = false
            )
        )

        val snapshot = TaskManagerForegroundResolver.extractSnapshot(entries)
        assertEquals("com.example.browser", snapshot.topPackage)
        assertNull(snapshot.pipPackage)
    }
}
