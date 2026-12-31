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
        // Android 16+ prints mSupportedRefreshRates from LocalDisplayAdapter. Android 12-15
        // expose the DisplayModeDirector mode maps instead, with the same SettingsObserver
        // policy fields on every release.
        val hasRates = dump.contains("mSupportedRefreshRates") ||
            dump.contains("mSupportedModesByDisplay") ||
            dump.contains("mDefaultModeByDisplay")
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
