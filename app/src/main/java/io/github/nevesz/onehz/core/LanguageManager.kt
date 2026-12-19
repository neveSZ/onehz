package io.github.nevesz.onehz.core

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/** In-app language selector backed by AppCompat's per-app locales. */
object LanguageManager {
    const val SYSTEM = "system"
    const val EN = "en"
    const val PT = "pt-BR"
    const val ES = "es"
    const val DE = "de"
    const val RU = "ru"
    const val ZH = "zh-CN"
    const val ID = "id"

    val options = listOf(SYSTEM, PT, EN, ES, DE, RU, ZH, ID)

    fun current(): String {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return SYSTEM
        val tag = locales[0]?.toLanguageTag() ?: return SYSTEM
        return when {
            tag.startsWith("pt") -> PT
            tag.startsWith("es") -> ES
            tag.startsWith("de") -> DE
            tag.startsWith("ru") -> RU
            tag.startsWith("zh") -> ZH
            tag.startsWith("id") || tag.startsWith("in") -> ID
            tag.startsWith("en") -> EN
            else -> SYSTEM
        }
    }

    fun set(tag: String) {
        if (tag == SYSTEM) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
        } else {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
        }
    }
}
