package io.github.nevesz.onehz.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoreVerifierTest {

    @Test
    fun `absent original matches absent current value`() {
        assertTrue(RestoreVerifier.matches(null, null))
        assertTrue(RestoreVerifier.matches("", null))
        assertTrue(RestoreVerifier.matches(null, ""))
        assertTrue(RestoreVerifier.matches("", ""))
    }

    @Test
    fun `captured value matches identical read back`() {
        assertTrue(RestoreVerifier.matches("60", "60"))
        assertTrue(RestoreVerifier.matches("120.0", "120.0"))
        assertTrue(RestoreVerifier.matches("0", "0"))
    }

    @Test
    fun `captured value does not match different or missing read back`() {
        assertFalse(RestoreVerifier.matches("60", "120"))
        assertFalse(RestoreVerifier.matches("60", null))
        assertFalse(RestoreVerifier.matches("60", ""))
        assertFalse(RestoreVerifier.matches(null, "60"))
    }
}
