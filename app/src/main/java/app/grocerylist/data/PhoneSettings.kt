package app.grocerylist.data

import android.content.Context
import androidx.core.content.edit
import app.grocerylist.R
import org.json.JSONArray

/** Settings of this phone only (never shared, never merged). The template is kept here, not in a list. */
class PhoneSettings(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("phone", Context.MODE_PRIVATE)

    /** Inventory is on at first start (spec 4). */
    var inventoryOn: Boolean
        get() = prefs.getBoolean(KEY_INVENTORY, true)
        set(value) = prefs.edit { putBoolean(KEY_INVENTORY, value) }

    var firstStartDone: Boolean
        get() = prefs.getBoolean(KEY_FIRST_START, false)
        set(value) = prefs.edit { putBoolean(KEY_FIRST_START, value) }

    /** The template the user saved, or the twelve names in the phone's language when none is saved. */
    fun template(): List<String> {
        val saved = prefs.getString(KEY_TEMPLATE, null) ?: return defaultTemplate()
        val array = JSONArray(saved)
        return List(array.length()) { array.getString(it) }
    }

    fun saveTemplate(names: List<String>) {
        prefs.edit { putString(KEY_TEMPLATE, JSONArray(names).toString()) }
    }

    /** Reset: forgets the saved template, so the names come back in the phone's language. */
    fun resetTemplate() {
        prefs.edit { remove(KEY_TEMPLATE) }
    }

    fun defaultTemplate(): List<String> = app.resources.getStringArray(R.array.template_names).toList()

    private companion object {
        const val KEY_INVENTORY = "inventory_on"
        const val KEY_FIRST_START = "first_start_done"
        const val KEY_TEMPLATE = "template"
    }
}
