package app.grocerylist.ui

import androidx.annotation.StringRes
import app.grocerylist.R
import app.grocerylist.data.Access
import app.grocerylist.shared.Refusal

/** The text a page shows for a refused edit. Every page uses this, so the wording is in one place. */
@StringRes
fun Refusal.textRes(): Int = when (this) {
    Refusal.COUNTER_LIMIT -> R.string.refusal_counter
    Refusal.RELAY_LIMIT -> R.string.refusal_relay_limit
    Refusal.ITEM_GONE -> R.string.refusal_item_gone
    Refusal.CATEGORY_GONE -> R.string.refusal_category_gone
    Refusal.NUMBER_LIMIT -> R.string.refusal_number
    Refusal.SIZE_LIMIT -> R.string.refusal_size
}

/** The text that explains why a list is read-only, or null when it is writable. */
@StringRes
fun Access.readOnlyTextRes(): Int? = when (this) {
    Access.WRITABLE -> null
    Access.NO_KEYS -> R.string.readonly_no_keys
    Access.KEYS_DAMAGED -> R.string.keyfile_damaged
    Access.LEFT -> R.string.readonly_left
    Access.MOVING -> R.string.readonly_moving
    Access.GONE -> R.string.editor_list_gone
}
