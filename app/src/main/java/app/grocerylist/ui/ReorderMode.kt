package app.grocerylist.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.shared.ListState
import app.grocerylist.shared.itemsOf
import app.grocerylist.shared.visibleCategories
import app.grocerylist.ui.components.GripIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** One drag in progress. [isCategory] moves a category block; otherwise one item. [k] is the place among the other shown rows. */
data class DragPreview(val isCategory: Boolean, val id: String, val categoryId: String?, val k: Int)

/** What the reorder code reads from the page: the list and the filter. */
class ReorderEnv(val state: ListState, val toBuyOnly: Boolean, val kept: Set<String>)

/** Under the filter, an item is shown when it is to buy or was ticked in this visit. */
internal fun shownItem(env: ReorderEnv, id: String): Boolean =
    !env.toBuyOnly || env.state.items.getValue(id).toBuy.value || id in env.kept

internal fun shownItems(env: ReorderEnv, categoryId: String): List<String> =
    itemsOf(env.state, categoryId).filter { shownItem(env, it) }

internal fun shownCategories(env: ReorderEnv): List<String> =
    visibleCategories(env.state).filter { !env.toBuyOnly || shownItems(env, it).isNotEmpty() }

/** The index in [all] that matches place [k] among [shown]; both lists leave the moved row out. */
internal fun placeIndex(all: List<String>, shown: List<String>, k: Int): Int = when {
    k < shown.size -> all.indexOf(shown[k])
    shown.isEmpty() -> all.size
    else -> all.indexOf(shown.last()) + 1
}

/**
 * The place for a block whose centre is [centre], among [keys] (the other shown rows, in order). [layout] maps the
 * keys on screen to (offset, size). Rows above the screen count as above the block.
 */
internal fun insertionPoint(keys: List<String>, layout: Map<String, Pair<Float, Float>>, centre: Float, mid: Float): Int {
    val first = keys.indexOfFirst { it in layout }
    if (first < 0) return if (centre < mid) 0 else keys.size
    var k = first
    for (j in first until keys.size) {
        val (offset, size) = layout[keys[j]] ?: break
        if (offset + size / 2 < centre) k++ else break
    }
    return k
}

/**
 * What the drag code reads from a page. Rows are categories (isCategory, no categoryId) or the items of one category.
 * [rowKey] is the key the page gives the row in its lazy list. [move] writes one move: the page does the edit.
 */
internal interface ReorderSource {
    fun all(isCategory: Boolean, categoryId: String?): List<String>
    fun shown(isCategory: Boolean, categoryId: String?): List<String>
    fun rowKey(isCategory: Boolean, id: String): String
    suspend fun move(isCategory: Boolean, categoryId: String?, id: String, to: Int)
}

/**
 * Drag and drop for Reorder mode. The rows follow the finger while the list shows the new order (only in memory).
 * One edit is written when the finger lifts. A change from outside ends the drag: [cancel] runs, nothing is written.
 */
internal class ReorderController(
    private val listState: LazyListState,
    private val scope: CoroutineScope,
    private val haptic: HapticFeedback,
    private val edgePx: Float,
) {
    /** Set by the page on every composition, before any gesture reads it. */
    var source: ReorderSource? = null
    var preview by mutableStateOf<DragPreview?>(null)
        private set
    private var dy by mutableFloatStateOf(0f)
    private var anchor: String? = null
    private var startOffset = 0f
    private var height = 0f

    val dragging: Boolean get() = anchor != null

    fun begin(rowKey: String, isCategory: Boolean, id: String, categoryId: String?) {
        val src = source ?: return
        val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == rowKey } ?: return
        val shown = src.shown(isCategory, if (isCategory) null else categoryId ?: return)
        anchor = rowKey
        scrollToRestore = null
        startOffset = info.offset.toFloat()
        height = info.size.toFloat()
        dy = 0f
        preview = DragPreview(isCategory, id, categoryId, shown.indexOf(id).coerceAtLeast(0))
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun drag(amount: Float) {
        if (!dragging) return
        dy += amount
        updateK()
    }

    /** Moves the preview to the place under the dragged block. */
    fun updateK() {
        val p = preview ?: return
        val src = source ?: return
        val layout = listState.layoutInfo
        val rows = layout.visibleItemsInfo.mapNotNull { info ->
            (info.key as? String)?.let { it to (info.offset.toFloat() to info.size.toFloat()) }
        }.toMap()
        val keys = src.shown(p.isCategory, if (p.isCategory) null else p.categoryId ?: return)
            .filter { it != p.id }.map { src.rowKey(p.isCategory, it) }
        val centre = startOffset + dy + height / 2
        val mid = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
        val k = insertionPoint(keys, rows, centre, mid)
        if (k != p.k) preview = p.copy(k = k)
    }

    /** How far the rows of the dragged block are moved from their place: they stay under the finger. */
    fun translation(): Float {
        val p = preview ?: return 0f
        val key = if (p.isCategory) "c:${p.id}" else "i:${p.id}"
        val now = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset ?: return 0f
        return startOffset + dy - now
    }

    /** One step of scrolling while the finger is near the top or bottom edge. */
    suspend fun autoScroll() {
        if (!dragging) return
        val layout = listState.layoutInfo
        val centre = startOffset + dy + height / 2
        val top = layout.viewportStartOffset
        val bottom = layout.viewportEndOffset
        val step = when {
            centre < top + edgePx -> -((top + edgePx - centre) / 4f).coerceAtMost(32f)
            centre > bottom - edgePx -> ((centre - (bottom - edgePx)) / 4f).coerceAtMost(32f)
            else -> 0f
        }
        if (step != 0f) listState.scrollBy(step)
        updateK()
    }

    /** Writes one move for the place the preview shows. Nothing is written when the place is the same. */
    fun end() {
        if (!dragging) return
        anchor = null
        val p = preview ?: return
        val src = source ?: return run { preview = null }
        val category = if (p.isCategory) null else p.categoryId ?: return run { preview = null }
        val all = src.all(p.isCategory, category)
        val from = all.indexOf(p.id)
        val to = placeIndex(
            all.filter { it != p.id },
            src.shown(p.isCategory, category).filter { it != p.id },
            p.k,
        )
        if (from == to) return run { preview = null }
        // The lazy list follows its first visible row by key: a row moved above it would shift the view by one row.
        // The page calls [restoreScroll] when the new state has arrived.
        scrollToRestore = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        scope.launch {
            // The new state clears the preview too (see cancel). This keeps the dragged order until the write is done.
            src.move(p.isCategory, category, p.id, to)
            preview = null
        }
    }

    private var scrollToRestore: Pair<Int, Int>? = null

    /** Puts the view back where it was before the last drop, once. Pages with a stored state call it after the state changed. */
    fun restoreScroll() {
        val (index, offset) = scrollToRestore ?: return
        scrollToRestore = null
        listState.requestScrollToItem(index, offset)
    }

    /** Ends a drag without writing: a change from outside, or the gesture was cancelled. */
    fun cancel() {
        anchor = null
        preview = null
    }
}

/** Drag from a grip. Long press starts it, so a row can still scroll with a plain swipe. */
internal fun Modifier.gripDrag(
    reorder: ReorderController,
    rowKey: String,
    isCategory: Boolean,
    id: String,
    categoryId: String?,
): Modifier = pointerInput(rowKey) {
    detectDragGesturesAfterLongPress(
        onDragStart = { reorder.begin(rowKey, isCategory, id, categoryId) },
        onDrag = { change, amount ->
            change.consume()
            reorder.drag(amount.y)
        },
        onDragEnd = { reorder.end() },
        onDragCancel = { reorder.cancel() },
    )
}

/** The grip at the right of a row in Reorder mode. Its long press starts the drag. */
@Composable
internal fun GripHandle(
    reorder: ReorderController,
    rowKey: String,
    isCategory: Boolean,
    id: String,
    categoryId: String?,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.list_grip)
    Box(
        modifier
            .size(56.dp)
            .gripDrag(reorder, rowKey, isCategory, id, categoryId)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(GripIcon, contentDescription = null, tint = appColors().textSecondary)
    }
}

/** Moves the rows of the dragged block with the finger. Read in the draw phase, so no recomposition per frame. */
internal fun Modifier.followingDrag(reorder: ReorderController, rowKey: String, categoryId: String?): Modifier =
    graphicsLayer {
        val p = reorder.preview ?: return@graphicsLayer
        val moving = if (p.isCategory) categoryId == p.id else rowKey == "i:${p.id}"
        if (moving) translationY = reorder.translation()
    }
