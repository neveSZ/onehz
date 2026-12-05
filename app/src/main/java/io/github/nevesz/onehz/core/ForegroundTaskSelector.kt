package io.github.nevesz.onehz.core

/**
 * Pure selection rule for a structured foreground task.
 *
 * Null fields mean that the platform did not expose the value; in that case the selection does
 * not reject the task. System UI is ignored because it is not a user app the engine should
 * follow.
 */
object ForegroundTaskSelector {

    private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

    fun select(packageName: String?, displayId: Int?, userId: Int?): String? {
        if (displayId != null && displayId != 0) return null
        if (userId != null && userId != 0) return null
        val pkg = packageName?.trim().orEmpty()
        if (!PACKAGE_NAME.matches(pkg)) return null
        if (pkg == "android" || pkg == "com.android.systemui") return null
        return pkg
    }
}
