package io.github.nevesz.onehz.shizuku

/** First-write capture: "" means the setting was absent, so restore deletes it. */
internal object RememberedSetting {

    fun stored(raw: String?): String =
        raw?.takeIf { it.isNotEmpty() && it != "null" } ?: ""

    fun deleteOnRestore(stored: String?): Boolean = stored.isNullOrEmpty()
}
