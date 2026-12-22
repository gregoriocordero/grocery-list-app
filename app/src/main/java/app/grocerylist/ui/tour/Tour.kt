package app.grocerylist.ui.tour

import androidx.annotation.StringRes
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.ui.appColors
import app.grocerylist.ui.components.ButtonRow
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle

/** One stop of a page tour: the part it points to ([id], set with [Modifier.tourStop]), a title and a text. */
data class TourStop(val id: String, @StringRes val title: Int, @StringRes val text: Int)

/**
 * The tour state of one page. [open] and [step] survive rotation and process death. [rects] holds the window
 * bounds of every part that is on screen; a stop whose part is missing is skipped.
 */
class TourState(val open: MutableState<Boolean>, val step: MutableIntState) {
    val rects = mutableStateMapOf<String, Rect>()
    /** The same parts in full, also what the page has scrolled out of sight. */
    val whole = mutableStateMapOf<String, Rect>()
    internal val requesters = HashMap<String, BringIntoViewRequester>()

    fun start() {
        step.intValue = 0
        open.value = true
    }

    fun close() {
        open.value = false
    }
}

/** Creates the tour state of a page; call it once per page, in composition. */
@Composable
fun rememberTour(): TourState {
    val open = rememberSaveable { mutableStateOf(false) }
    val step = rememberSaveable { mutableIntStateOf(0) }
    return remember { TourState(open, step) }
}

/** Marks this part as the tour stop [id]: records its bounds in the window while it is on screen. */
fun Modifier.tourStop(tour: TourState, id: String): Modifier = composed {
    val requester = remember { BringIntoViewRequester() }
    DisposableEffect(tour, id) {
        tour.requesters[id] = requester
        onDispose { tour.requesters.remove(id); tour.rects.remove(id); tour.whole.remove(id) }
    }
    Modifier.bringIntoViewRequester(requester).onGloballyPositioned {
        tour.rects[id] = it.boundsInWindow()
        tour.whole[id] = Rect(it.positionInWindow(), it.size.toSize())
    }
}

/** Where the current stop's part is, for tests. Screen readers do not read it. */
internal val TourPart = SemanticsPropertyKey<Rect>("TourPart")

/**
 * The tour over a page: dims everything except the current stop's part, and shows a card with "Step x of y",
 * Back, Next (Done on the last stop) and Close. Stops whose part is not on the page are not shown. The page scrolls the
 * part into view; the card is at the bottom, or at the top when the part stays under it there.
 * Put it last in the page's Box so it covers the page.
 */
@Composable
fun TourOverlay(stops: List<TourStop>, tour: TourState) {
    if (!tour.open.value) return
    val visible = stops.filter { it.id in tour.rects }
    if (visible.isEmpty()) {
        // After a rotation the parts have not reported their place yet: close only if none has a frame later.
        LaunchedEffect(tour) {
            withFrameNanos { }
            if (stops.none { it.id in tour.rects }) tour.close()
        }
        return
    }
    // The step counts in all [stops]: a lazy list may drop an earlier part while it scrolls to this one.
    val stop = visible.firstOrNull { stops.indexOf(it) >= tour.step.intValue } ?: visible.last()
    val index = visible.indexOf(stop)
    var cardHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val margin = with(density) { 16.dp.toPx() }
    val statusBar = WindowInsets.statusBars.getTop(density)
    val navigationBar = WindowInsets.navigationBars.getBottom(density)
    LaunchedEffect(stop.id, cardHeight) {
        val requester = tour.requesters[stop.id] ?: return@LaunchedEffect
        val size = tour.whole[stop.id]?.size ?: return@LaunchedEffect
        if (cardHeight == 0) return@LaunchedEffect
        // First its beginning, then also the room for the card under it: a part too tall for both keeps its beginning.
        requester.bringIntoView(Rect(0f, 0f, size.width, 1f))
        requester.bringIntoView(Rect(0f, 0f, size.width, size.height + cardHeight + margin + navigationBar))
    }
    var own by remember { mutableStateOf(Rect.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { own = it.boundsInWindow() }
            .pointerInput(Unit) { detectTapGestures { } }
            .drawBehind {
                val hole = tour.rects[stop.id]
                val path = Path().apply {
                    if (hole != null) addRoundRect(RoundRect(hole.translate(-own.topLeft).inflate(6.dp.toPx()), CornerRadius(12.dp.toPx())))
                }
                clipPath(path, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.45f)) }
            }
            .testTag("tour-spotlight")
            .semantics { tour.whole[stop.id]?.let { this[TourPart] = it } },
    )
    val part = tour.whole[stop.id]
    val atTop = part != null &&
        part.bottom > own.bottom - navigationBar - margin - cardHeight &&
        part.top >= own.top + statusBar + margin + cardHeight
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = if (atTop) Arrangement.Top else Arrangement.Bottom,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().onSizeChanged { cardHeight = it.height }.testTag("tour-card"),
            shape = RoundedCornerShape(16.dp),
            color = appColors().fill,
        ) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.tour_step, index + 1, visible.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = appColors().textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { tour.close() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.close))
                    }
                }
                Text(stringResource(stop.title), style = MaterialTheme.typography.titleMedium, color = appColors().textPrimary, modifier = Modifier.padding(top = 4.dp))
                Text(stringResource(stop.text), style = MaterialTheme.typography.bodyMedium, color = appColors().textPrimary, modifier = Modifier.padding(top = 4.dp))
                ButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp), equal = false) {
                    if (index > 0) {
                        PillButton(stringResource(R.string.tour_back), { tour.step.intValue = stops.indexOf(visible[index - 1]) }, style = PillStyle.TEXT)
                    }
                    val last = index == visible.lastIndex
                    PillButton(
                        stringResource(if (last) R.string.tour_done else R.string.tour_next),
                        { if (last) tour.close() else tour.step.intValue = stops.indexOf(visible[index + 1]) },
                    )
                }
            }
        }
    }
}
