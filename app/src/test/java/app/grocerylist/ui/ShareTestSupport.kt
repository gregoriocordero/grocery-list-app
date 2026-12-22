package app.grocerylist.ui

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.runBlocking

/** The button with this text (a title may carry the same words). */
fun ComposeContentTestRule.button(text: String): SemanticsNodeInteraction = awaitNode(hasText(text) and hasClickAction())

/** A text on the page, scrolled into view and shown. */
fun ComposeContentTestRule.shown(text: String, substring: Boolean = false): SemanticsNodeInteraction {
    // The page reads its list on a background thread: under load the first frame comes late.
    waitUntil(UI_WAIT_MS) { onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isNotEmpty() }
    // A fresh lookup each time: an interaction keeps the node it found, and the page may have replaced it since.
    fun node() = onNode(hasText(text, substring = substring))
    // Parts above that arrive later (members, relays, requests) push the text out of view again: scroll until it stays.
    waitUntil(UI_WAIT_MS) { runCatching { node().performScrollTo(); node().assertIsDisplayed() }.isSuccess }
    return node() // asserted above; a second look can come after the next part has pushed it away
}

fun ComposeContentTestRule.field(label: String): SemanticsNodeInteraction = awaitNode(hasSetTextAction() and hasText(label))

/**
 * The node that matches, once it is on the page. The page reads its list on a background thread and shows nothing for
 * the list until it has read it, so a lookup made at once can find no node (the Share tests failed that way under load).
 */
fun ComposeContentTestRule.awaitNode(matcher: SemanticsMatcher): SemanticsNodeInteraction {
    waitUntil(UI_WAIT_MS) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    return onNode(matcher)
}

fun ComposeContentTestRule.count(text: String, substring: Boolean = false): Int = onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().size

/**
 * The creator's page with every part on it: an invitation with its QR code, 11 requests with the flood notice and one
 * hidden request, one phone not switched after a removal, the relays opened. Invented names only.
 */
internal fun ShareWorld.fullCreatorPage(rule: androidx.compose.ui.test.junit4.ComposeContentTestRule, fontScale: Float = 1f, activity: () -> android.content.Context): ShareTools {
    val tools = tools(c.creatorPhone)
    // Member 1 is removed first: a removal closes the open invitations, and a key change leaves Member 2 not switched.
    runBlocking { tools.remove.remove(c.listId, c.phones[1].hex, emptySet(), emptySet(), c.hosts) }
    invite()
    runBlocking { c.creatorPhone.store.changeLocal(c.listId) { it.copy(unheard = org.json.JSONArray(listOf(c.phones[2].hex)).toString(), acceptedRelays = 1) } }
    rule.setContent {
        val d = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, fontScale)) {
            AppTheme { SharePage(c.listId, tools, onBack = {}) }
        }
    }
    rule.waitForIdle()
    // The page's first check of the requests must finish first: it would replace the requests put in below.
    rule.awaitRequestsRead(tools, c.listId)
    val inv = runBlocking { c.creatorPhone.store.read(c.listId)!!.invitations.values.single() }
    val reqs = (1..11).map { app.grocerylist.sync.PendingRequest(inv.id, "%064x".format(it), "Guest$it", 90) }
    val hidden = listOf(app.grocerylist.sync.PendingRequest(inv.id, "%064x".format(99), "Quiet", 400))
    tools.work(c.listId).open.value = app.grocerylist.sync.OpenRequests(listOf(app.grocerylist.sync.InvitationRequests(inv.id, inv.created, false, listOf("Dana"), true, reqs, hidden)), true)
    rule.waitForIdle()
    rule.button(activity().getString(app.grocerylist.R.string.share_relays_open)).performScrollTo().performClick()
    rule.waitForIdle()
    return tools
}

/**
 * Waits until the Share page has read its list: it shows the loading text until then. A tour started before that counts
 * only the parts on screen so far, so its "Step n of m" is wrong.
 */
fun ComposeContentTestRule.awaitShareLoaded(loading: String) {
    waitUntil(UI_WAIT_MS) { onAllNodes(hasText(loading)).fetchSemanticsNodes().isEmpty() }
    waitForIdle()
}

/**
 * Waits until the page's own reads of the requests are over: a read that ends later replaces what a test puts in. A page
 * reads twice when it opens (on resume and by its timer), and the second read may start only after the first has ended.
 */
internal fun ComposeContentTestRule.awaitRequestsRead(tools: ShareTools, listId: String) {
    waitUntil(UI_WAIT_MS) { !tools.work(listId).checking.value && tools.work(listId).open.value != null }
    waitForIdle()
    waitUntil(UI_WAIT_MS) { !tools.work(listId).checking.value }
}
