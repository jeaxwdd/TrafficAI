package com.trafficai.lpr.util

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * App language: TR (default) and EN.
 * The choice is kept in SharedPreferences and applied in attachBaseContext.
 */
object LocaleHelper {

    const val TR = "tr"
    const val EN = "en"

    private const val PREFS = "trafficai_prefs"
    private const val KEY_LANG = "lang"

    fun current(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LANG, TR) ?: TR

    fun set(context: Context, lang: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LANG, lang).apply()
    }

    fun toggle(context: Context): String {
        val next = if (current(context) == TR) EN else TR
        set(context, next)
        return next
    }

    fun wrap(base: Context): Context {
        val lang = current(base)
        val locale = Locale(lang)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
