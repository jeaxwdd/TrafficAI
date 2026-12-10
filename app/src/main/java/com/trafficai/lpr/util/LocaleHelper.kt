package com.trafficai.lpr.util

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * App language: one of [LANGS] (Turkish until the country is known).
 * The language button opens a list of [LANGS] by their own names.
 * The choice is kept in SharedPreferences and applied in attachBaseContext.
 */
object LocaleHelper {

    const val TR = "tr"
    const val EN = "en"
    /** App languages, shown by their own names in the language list. */
    val LANGS = linkedMapOf(
        "tr" to "Türkçe", "en" to "English", "es" to "Español", "zh" to "中文", "hi" to "हिन्दी", "ar" to "العربية",
        "fr" to "Français", "de" to "Deutsch", "it" to "Italiano", "pt" to "Português", "ru" to "Русский",
        "pl" to "Polski", "nl" to "Nederlands", "uk" to "Українська", "ro" to "Română", "el" to "Ελληνικά", "sv" to "Svenska",
    )

    private const val PREFS = "trafficai_prefs"
    private const val KEY_LANG = "lang"
    /** Language from the country (only while the user has not picked one). */
    private const val KEY_AUTO = "lang_auto"

    fun current(context: Context): String {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getString(KEY_LANG, null) ?: p.getString(KEY_AUTO, TR) ?: TR
    }

    fun picked(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY_LANG)

    fun setAuto(context: Context, lang: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_AUTO, lang).apply()
    }

    fun set(context: Context, lang: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LANG, lang).apply()
    }

    fun wrap(base: Context): Context {
        val lang = current(base)
        // Latin digits in every language (Arabic would format numbers as ٠١٢: HUD font, CSV and plates use 0-9).
        val locale = Locale.forLanguageTag("$lang-u-nu-latn")
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        // Always left-to-right: the HUD and the camera controls keep their places in Arabic too.
        config.setLayoutDirection(Locale.ENGLISH)
        return base.createConfigurationContext(config)
    }
}
