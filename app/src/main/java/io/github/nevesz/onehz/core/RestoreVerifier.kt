package io.github.nevesz.onehz.core

/**
 * Compares a captured setting value with the value read back after a restore attempt.
 *
 * An absent original value is represented by an empty string. Restoring it means the setting
 * is absent again, so an empty or null read-back both count as a match.
 */
object RestoreVerifier {
    fun matches(expected: String?, actual: String?): Boolean {
        val expectedValue = expected?.takeIf { it.isNotEmpty() }
        val actualValue = actual?.takeIf { it.isNotEmpty() }
        return expectedValue == actualValue
    }
}
