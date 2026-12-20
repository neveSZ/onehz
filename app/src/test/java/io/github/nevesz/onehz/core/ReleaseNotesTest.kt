package io.github.nevesz.onehz.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseNotesTest {

    @Test
    fun `locale tags map to the generated asset tags`() {
        assertEquals("pt-BR", ReleaseNotes.tagForLanguage("pt-BR"))
        assertEquals("pt-BR", ReleaseNotes.tagForLanguage("pt"))
        assertEquals("pt-BR", ReleaseNotes.tagForLanguage("pt_PT"))
        assertEquals("es", ReleaseNotes.tagForLanguage("es-ES"))
        assertEquals("de", ReleaseNotes.tagForLanguage("de-DE"))
        assertEquals("ru", ReleaseNotes.tagForLanguage("ru-RU"))
        assertEquals("zh-CN", ReleaseNotes.tagForLanguage("zh-Hans-CN"))
        assertEquals("id", ReleaseNotes.tagForLanguage("id-ID"))
        assertEquals("id", ReleaseNotes.tagForLanguage("in"))
        assertEquals("en", ReleaseNotes.tagForLanguage("en-US"))
        assertEquals("en", ReleaseNotes.tagForLanguage("ja-JP"))
        assertEquals("en", ReleaseNotes.tagForLanguage(null))
    }

    @Test
    fun `the same version does nothing`() {
        assertEquals(
            ReleaseNotes.Decision.NONE,
            ReleaseNotes.initialDecision(
                seenVersion = 1030500,
                currentVersion = 1030500,
                setupCompleted = true
            )
        )
        assertEquals(
            ReleaseNotes.Decision.NONE,
            ReleaseNotes.initialDecision(
                seenVersion = 1030500,
                currentVersion = 1030500,
                setupCompleted = false
            )
        )
    }

    @Test
    fun `a fresh install records the version silently`() {
        assertEquals(
            ReleaseNotes.Decision.MARK_SEEN,
            ReleaseNotes.initialDecision(
                seenVersion = 0,
                currentVersion = 1030500,
                setupCompleted = false
            )
        )
    }

    @Test
    fun `an update of a configured install shows the notes`() {
        assertEquals(
            ReleaseNotes.Decision.SHOW,
            ReleaseNotes.initialDecision(
                seenVersion = 1030400,
                currentVersion = 1030500,
                setupCompleted = true
            )
        )
    }

    @Test
    fun `a configured install without a record is treated as an update`() {
        assertEquals(
            ReleaseNotes.Decision.SHOW,
            ReleaseNotes.initialDecision(
                seenVersion = 0,
                currentVersion = 1030500,
                setupCompleted = true
            )
        )
    }

    @Test
    fun `a downgrade only syncs the recorded version`() {
        assertEquals(
            ReleaseNotes.Decision.MARK_SEEN,
            ReleaseNotes.initialDecision(
                seenVersion = 1030500,
                currentVersion = 1030400,
                setupCompleted = true
            )
        )
    }

    @Test
    fun `an invalid current version is ignored`() {
        assertEquals(
            ReleaseNotes.Decision.NONE,
            ReleaseNotes.initialDecision(
                seenVersion = 0,
                currentVersion = 0,
                setupCompleted = true
            )
        )
    }
}
