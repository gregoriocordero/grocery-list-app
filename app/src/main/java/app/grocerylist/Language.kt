package app.grocerylist

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * The language of the app. Android 13 and later keep the choice themselves (the app language in the phone's settings);
 * older versions do not, so the app keeps it and puts it on its resources.
 */
object Language {
    enum class Choice(val tag: String) { PHONE(""), ENGLISH("en"), ITALIAN("it") }

    private const val PREFS = "language"
    private const val KEY = "tag"

    /** Tests set this to false: they have no Android image below 13 to run the older path on. */
    @Volatile internal var systemKeeps = true

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun choice(tag: String?) = Choice.entries.find { it.tag == tag } ?: Choice.PHONE

    /** The choice the app keeps itself; null where the system keeps it. */
    internal fun kept(context: Context): Choice? =
        if (Build.VERSION.SDK_INT >= 33 && systemKeeps) null else choice(prefs(context).getString(KEY, null))

    fun get(context: Context): Choice = kept(context) ?: run {
        val own = if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java).applicationLocales else null
        choice(own?.get(0)?.language)
    }

    /**
     * Stores [choice]. Where the system keeps it, it also restarts the page; elsewhere the caller recreates the activity.
     * False when the write failed (a full disk): then the old choice stays.
     */
    suspend fun set(context: Context, choice: Choice): Boolean {
        val old = kept(context)
        if (old == null) {
            if (Build.VERSION.SDK_INT >= 33) {
                context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(choice.tag)
            }
            return true
        }
        return withContext(Dispatchers.IO) {
            val ok = prefs(context).edit().putString(KEY, choice.tag).commit()
            if (!ok) prefs(context).edit().putString(KEY, old.tag).commit()
            ok
        }
    }

    /** A choice made before the phone was updated to Android 13 goes to the system, once. */
    fun handOver(context: Context) {
        if (Build.VERSION.SDK_INT < 33 || !systemKeeps) return
        val tag = prefs(context).getString(KEY, null) ?: return
        val system = context.getSystemService(LocaleManager::class.java)
        // One picked in the phone's settings since the update is the newer choice.
        if (tag.isNotEmpty() && system.applicationLocales.isEmpty) system.applicationLocales = LocaleList.forLanguageTags(tag)
        prefs(context).edit { remove(KEY) }
    }

    /** [base] in the chosen language, which also becomes the default for dates and capitals. */
    fun wrap(base: Context): Context {
        val choice = kept(base) ?: return base
        val locales = if (choice == Choice.PHONE) Resources.getSystem().configuration.locales else LocaleList(Locale.forLanguageTag(choice.tag))
        LocaleList.setDefault(locales)
        if (choice == Choice.PHONE) return base
        // fontScale 0: only the language is overridden, the text size stays the phone's.
        return base.createConfigurationContext(Configuration().apply { fontScale = 0f; setLocales(locales) })
    }
}
