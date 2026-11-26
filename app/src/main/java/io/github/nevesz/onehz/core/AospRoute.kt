package io.github.nevesz.onehz.core

/**
 * Cached result of the privileged AOSP display-route probe. The binder call happens once on
 * service connect; UI and policy code only read this volatile state.
 */
object AospRoute {
    @Volatile
    var verified: Boolean = false
        private set

    @Volatile
    var detail: String = ""
        private set

    fun evaluate(capabilities: String?) {
        val dump = capabilities.orEmpty()
        val hasRates = dump.contains("mSupportedRefreshRates")
        val hasPolicy = dump.contains("mDefaultPeakRefreshRate") ||
            dump.contains("mDefaultRefreshRate")
        verified = hasRates && hasPolicy
        detail = if (verified) "AOSP DisplayModeDirector" else "AOSP route not found"
    }

    fun reset() {
        verified = false
        detail = ""
    }
}
