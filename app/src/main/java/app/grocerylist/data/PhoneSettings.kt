package app.grocerylist.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.grocerylist.R
import app.grocerylist.messages.Limits
import app.grocerylist.relay.DefaultRelays
import app.grocerylist.relay.RelayAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.Locale

/** Settings of this phone only (never shared, never merged). The template is kept here, not in a list. */
class PhoneSettings internal constructor(context: Context, private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context, context.applicationContext.getSharedPreferences("phone", Context.MODE_PRIVATE))

    private val app = context.applicationContext

    /**
     * Inventory is on at first start. The setter is for set-up and tests; pages call [setInventoryOn], which
     * reports a write that failed.
     */
    var inventoryOn: Boolean
        get() = prefs.getBoolean(KEY_INVENTORY, true)
        set(value) = prefs.edit { putBoolean(KEY_INVENTORY, value) }

    var autoUpdateOn: Boolean
        // Off by default; a damaged value counts as off, so it never causes a request.
        get() = runCatching { prefs.getBoolean(KEY_AUTO_UPDATE, false) }.getOrDefault(false)
        set(value) = prefs.edit { putBoolean(KEY_AUTO_UPDATE, value) }

    /** The short vibration of the buttons; on by default. */
    var tapHapticsOn: Boolean
        get() = prefs.getBoolean(KEY_TAP_HAPTICS, true)
        set(value) = prefs.edit { putBoolean(KEY_TAP_HAPTICS, value) }

    var firstStartDone: Boolean
        get() = prefs.getBoolean(KEY_FIRST_START, false)
        set(value) = prefs.edit { putBoolean(KEY_FIRST_START, value) }

    /**
     * Writes with commit off the main thread. False when the write failed (a full disk): then the old value is put back
     * in memory too, so the stored value and the page agree, and a later write cannot save the failed one.
     */
    private suspend fun write(change: SharedPreferences.Editor.() -> Unit, undo: SharedPreferences.Editor.() -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val ok = try { prefs.edit().apply(change).commit() } catch (e: RuntimeException) { false }
            if (!ok) try { prefs.edit().apply(undo).commit() } catch (e: RuntimeException) { }
            ok
        }

    suspend fun setInventoryOn(value: Boolean): Boolean {
        val old = prefs.contains(KEY_INVENTORY).let { has -> if (has) prefs.getBoolean(KEY_INVENTORY, true) else null }
        return write({ putBoolean(KEY_INVENTORY, value) }, { if (old == null) remove(KEY_INVENTORY) else putBoolean(KEY_INVENTORY, old) })
    }

    suspend fun setAutoUpdateOn(value: Boolean): Boolean {
        val old = autoUpdateOn
        return write({ putBoolean(KEY_AUTO_UPDATE, value) }, { putBoolean(KEY_AUTO_UPDATE, old) })
    }

    suspend fun setTapHapticsOn(value: Boolean): Boolean {
        val old = tapHapticsOn
        return write({ putBoolean(KEY_TAP_HAPTICS, value) }, { putBoolean(KEY_TAP_HAPTICS, old) })
    }

    suspend fun setFirstStartDone(value: Boolean): Boolean = write({ putBoolean(KEY_FIRST_START, value) }, { remove(KEY_FIRST_START) })

    /** The template the user saved, or the twelve names in the phone's language when none is saved. */
    fun template(): List<String> {
        val saved = prefs.getString(KEY_TEMPLATE, null) ?: return defaultTemplate()
        val array = JSONArray(saved)
        return List(array.length()) { array.getString(it) }
    }

    /** The saved template as it is stored, or null when none is saved (the default applies). */
    fun savedTemplate(): List<String>? = prefs.getString(KEY_TEMPLATE, null)?.let { saved ->
        val array = JSONArray(saved)
        List(array.length()) { array.getString(it) }
    }

    /** Saves [names] as the template; null forgets it, so the names come back in the phone's language. False when the write failed. */
    suspend fun setTemplate(names: List<String>?): Boolean {
        val old = prefs.getString(KEY_TEMPLATE, null)
        return write(
            { if (names == null) remove(KEY_TEMPLATE) else putString(KEY_TEMPLATE, JSONArray(names).toString()) },
            { if (old == null) remove(KEY_TEMPLATE) else putString(KEY_TEMPLATE, old) },
        )
    }

    /** For set-up and tests (blocking, no failure report); pages call [setTemplate]. */
    fun saveTemplate(names: List<String>) {
        prefs.edit { putString(KEY_TEMPLATE, JSONArray(names).toString()) }
    }

    /** For set-up and tests (blocking, no failure report); pages call [setTemplate] with null. */
    fun resetTemplate() {
        prefs.edit { remove(KEY_TEMPLATE) }
    }

    /** Each change reads the list and writes it inside this lock, so two changes at once cannot lose one. */
    private val relayLock = Mutex()

    /** The phone's own relay hosts, in order: the saved list, or the defaults until the person changes it. */
    fun relays(): List<String> {
        val saved = prefs.getString(KEY_RELAYS, null) ?: return DefaultRelays.hosts()
        val array = JSONArray(saved)
        return List(array.length()) { array.getString(it) }
    }

    /** Adds a host (lower-cased), checked with the relay package's rule. Nothing changes unless the result is ADDED. SAVE_FAILED: the write failed, the old list stays. */
    suspend fun addRelay(host: String): RelayChange = relayLock.withLock {
        val h = host.lowercase(Locale.ROOT)
        val current = relays()
        when {
            RelayAddress.url(h) == null -> RelayChange.NOT_A_RELAY
            h in current -> RelayChange.ALREADY_THERE
            current.size >= Limits.MAX_RELAYS -> RelayChange.FULL
            else -> if (saveRelays(current + h)) RelayChange.ADDED else RelayChange.SAVE_FAILED
        }
    }

    /** False when the write failed (a full disk): the old list stays. */
    suspend fun removeRelay(host: String): Boolean = relayLock.withLock { saveRelays(relays() - host.lowercase(Locale.ROOT)) }

    /** Reset: forgets the saved list, so the defaults come back. False when the write failed. */
    suspend fun resetRelays(): Boolean = relayLock.withLock {
        val old = prefs.getString(KEY_RELAYS, null)
        write({ remove(KEY_RELAYS) }, { if (old == null) remove(KEY_RELAYS) else putString(KEY_RELAYS, old) })
    }

    private suspend fun saveRelays(hosts: List<String>): Boolean {
        val old = prefs.getString(KEY_RELAYS, null)
        return write({ putString(KEY_RELAYS, JSONArray(hosts).toString()) }, { if (old == null) remove(KEY_RELAYS) else putString(KEY_RELAYS, old) })
    }

    fun defaultTemplate(): List<String> = app.resources.getStringArray(R.array.template_names).toList()

    private companion object {
        const val KEY_INVENTORY = "inventory_on"
        const val KEY_FIRST_START = "first_start_done"
        const val KEY_TEMPLATE = "template"
        const val KEY_RELAYS = "relays"
        const val KEY_TAP_HAPTICS = "tap_haptics"
        const val KEY_AUTO_UPDATE = "update_check"
    }
}

/** What [PhoneSettings.addRelay] did. Each value has its own text on the Settings page. */
enum class RelayChange { ADDED, NOT_A_RELAY, ALREADY_THERE, FULL, SAVE_FAILED }
