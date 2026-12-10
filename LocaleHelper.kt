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
    /** Language from the country (only while the user has not picked one with the TR/EN button). */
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
