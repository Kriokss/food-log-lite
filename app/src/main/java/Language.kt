package app.foodlog

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList

/** Android 13 has a language setting per app, which also shows up in system settings. Older versions keep the choice here. */
object Language {
    private val builtIn = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private fun prefs(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun set(activity: Activity, tag: String) {
        if (builtIn) {
            activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            prefs(activity).edit().putString("language", tag).apply()
            activity.recreate()
        }
    }

    /** Call before the activity loads anything. */
    fun apply(activity: Activity) {
        if (builtIn) return
        val tag = prefs(activity.baseContext).getString("language", null) ?: return
        val locales = LocaleList.forLanguageTags(tag)
        LocaleList.setDefault(locales) // for numbers and dates
        activity.applyOverrideConfiguration(Configuration().apply { setLocales(locales) })
    }
}
