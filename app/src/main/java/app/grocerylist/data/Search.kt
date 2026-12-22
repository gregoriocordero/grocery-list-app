package app.grocerylist.data

import app.grocerylist.shared.ListState
import app.grocerylist.shared.groups
import java.text.Normalizer
import java.util.Locale

/** One item that matches a search; [category] is null when the item's category is unknown here. */
data class SearchHit(
    val listId: String,
    val listName: String,
    val itemId: String,
    val name: String,
    val category: String?,
    val toBuy: Boolean,
)

private val combiningMarks = "\\p{Mn}+".toRegex()

/** Lower case with the accents removed, so "Purè" and "pure" compare equal. */
private fun fold(text: String): String =
    combiningMarks.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

/** The items whose name holds [query], in the order of the pages: lists by name, then categories and items. */
fun searchItems(states: List<ListState>, query: String): List<SearchHit> {
    val needle = fold(query.trim())
    if (needle.isEmpty()) return emptyList()
    return states
        .sortedWith(compareBy({ it.name.value.lowercase(Locale.ROOT) }, { it.name.value }, { it.id }))
        .flatMap { s ->
            groups(s).flatMap { g ->
                g.items.mapNotNull { id ->
                    val item = s.items.getValue(id)
                    if (needle !in fold(item.name.value)) null
                    else SearchHit(s.id, s.name.value, id, item.name.value, g.name, item.toBuy.value)
                }
            }
        }
}
