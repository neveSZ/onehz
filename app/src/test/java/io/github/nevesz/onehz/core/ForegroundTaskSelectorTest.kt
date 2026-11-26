package io.github.nevesz.onehz.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundTaskSelectorTest {

    @Test
    fun `selects the default display task in the current user`() {
        assertEquals(
            "com.google.android.youtube",
            ForegroundTaskSelector.select("com.google.android.youtube", 0, 0)
        )
    }

    @Test
    fun `missing metadata does not reject a valid package`() {
        assertEquals("io.github.nevesz.onehz", ForegroundTaskSelector.select("io.github.nevesz.onehz", null, null))
    }

    @Test
    fun `other display and other user are rejected`() {
        assertNull(ForegroundTaskSelector.select("com.google.android.youtube", 1, 0))
        assertNull(ForegroundTaskSelector.select("com.google.android.youtube", 0, 150))
    }

    @Test
    fun `system components and invalid packages are rejected`() {
        assertNull(ForegroundTaskSelector.select("com.android.systemui", 0, 0))
        assertNull(ForegroundTaskSelector.select("android", 0, 0))
        assertNull(ForegroundTaskSelector.select("", 0, 0))
        assertNull(ForegroundTaskSelector.select("not a package", 0, 0))
    }
}
