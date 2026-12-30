package com.dostup.app.ui

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/** The three languages bundled in the app. */
enum class AppLanguage(val tag: String, val nativeName: String) {
    EN("en", "English"),
    FA("fa", "فارسی"),
    RU("ru", "Русский");

    companion object {
        fun fromTag(tag: String?): AppLanguage? =
            entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) }

        /** Maps the active configuration locale to whichever bundled string set Android is displaying. */
        fun active(locale: Locale): AppLanguage = when (locale.language.lowercase(Locale.ROOT)) {
            "en" -> EN
            "fa" -> FA
            else -> RU
        }
    }
}

/**
 * In-app per-app language switcher that works identically on Android TV and phones across API 26+.
 * Uses Android 13+'s native [LocaleManager] (without launching the missing TV system settings screen)
 * and falls back to a persisted configuration override on API 26-32.
 */
object AppLocale {
    private const val PREFS_NAME = "dostup"
    private const val KEY_LANGUAGE = "app_language"

    fun apply(context: Context, language: AppLanguage) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = context.getSystemService(LocaleManager::class.java)
            if (manager != null) {
                manager.applicationLocales = LocaleList.forLanguageTags(language.tag)
                return
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language.tag)
            .apply()
        (context as? Activity)?.recreate()
    }

    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val saved = base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LANGUAGE, null)
        val language = AppLanguage.fromTag(saved) ?: return base
        val locale = Locale.forLanguageTag(language.tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    /**
     * Returns a context configured for the active in-app language on API 26-32 (so long-lived
     * Application/Service contexts reflect runtime language changes too). No-op on API 33+.
     */
    fun localized(context: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return context
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LANGUAGE, null)
        val language = AppLanguage.fromTag(saved) ?: return context
        if (context.resources.configuration.locales[0]?.language.equals(language.tag, ignoreCase = true)) {
            return context
        }
        val locale = Locale.forLanguageTag(language.tag)
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return context.createConfigurationContext(config)
    }
}
