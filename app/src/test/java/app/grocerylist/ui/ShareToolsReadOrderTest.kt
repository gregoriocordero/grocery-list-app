package app.grocerylist.ui

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicBoolean

/** A read of the requests that started before a Hide must not put the hidden request back. */
@RunWith(RobolectricTestRunner::class)
class ShareToolsReadOrderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun await(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + UI_WAIT_MS
        while (!cond() && System.currentTimeMillis() < end) Thread.sleep(10)
        assertTrue(cond())
    }

    @Test
    fun `a slow read that ends after Hide does not show the request again`() {
        val world = ShareWorld(tmp.root)
        val listId = world.c.listId
        val dana = world.joiner(world.invite().link, "Dana")
        val tools = world.tools(world.c.creatorPhone)
        val held = CompletableDeferred<Unit>()
        val first = AtomicBoolean(true)
        val asked = AtomicBoolean(false)
        world.relays.beforeQuery = { if (first.getAndSet(false)) { asked.set(true); held.await() } }
        val work = tools.work(listId)
        tools.check(listId)
        await { asked.get() }
        assertTrue(tools.hide(listId, dana.hex, true))
        // Without the order the Hide's own read ends here, before the older one.
        val end = System.currentTimeMillis() + 2_000
        while (work.busy.value && System.currentTimeMillis() < end) Thread.sleep(10)
        held.complete(Unit)
        await { !work.busy.value && !work.checking.value }
        assertEquals(emptyList<String>(), work.open.value!!.invitations.single().requests.map { it.name })
        assertEquals(listOf("Dana"), work.open.value!!.invitations.single().hidden.map { it.name })
    }
}
