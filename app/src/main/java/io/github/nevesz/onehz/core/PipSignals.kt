package io.github.nevesz.onehz.core

/**
 * Parses the pinned/PiP task from either a direct package name (returned by the structured
 * ActivityTaskManager Binder lookup) or the fallback activity dump.
 */
object PipSignals {
    private val PACKAGE_NAME = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$""")
    private val TASK_PATTERN = Regex("""A=\d+:([A-Za-z0-9_.]+)[^}]*mode=pinned""")

    fun packageName(dump: String?): String? {
        if (dump.isNullOrBlank()) return null
        val trimmed = dump.trim()
        if (PACKAGE_NAME.matches(trimmed)) return trimmed
        return TASK_PATTERN.find(dump)?.groupValues?.getOrNull(1)
    }
}
