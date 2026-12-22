package app.grocerylist.ui

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.messages.Welcome
import app.grocerylist.relay.PublishStatus
import app.grocerylist.sync.DeleteResult
import app.grocerylist.sync.LeaveResult
import app.grocerylist.sync.RelayChange
import app.grocerylist.sync.RemoveRefusal
import app.grocerylist.sync.SharingRefusal
import app.grocerylist.sync.Sync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/** Every result of the sharing logic has its own text, in English and in Italian, with the same placeholders. */
@RunWith(RobolectricTestRunner::class)
class SharePageTextsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun inLocale(l: Locale): Context = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(l) })
    private val en = inLocale(Locale.ENGLISH)
    private val it = inLocale(Locale.ITALIAN)

    private val refusals: List<SharingRefusal> = listOf(
        SharingRefusal.NoList, SharingRefusal.NoKeys, SharingRefusal.NotWritable, SharingRefusal.NotCreator, SharingRefusal.BadCreatorName,
        SharingRefusal.BadRelays, SharingRefusal.NoRelay, SharingRefusal.NoSuchInvitation, SharingRefusal.InvitationClosed,
        SharingRefusal.AlreadyUsed("Dana"), SharingRefusal.CodeMismatch, SharingRefusal.RequestNotFound, SharingRefusal.RequestChanged,
        SharingRefusal.ListFull, SharingRefusal.AlreadyMember, SharingRefusal.CounterLimit, SharingRefusal.EpochChanged, SharingRefusal.NoBundle,
    ) + Welcome.Refusal.values().map { SharingRefusal.CannotWelcome(it) }

    private val outcomes: List<Sync.Outcome> = listOf(
        Sync.Outcome.Done(0, 10, true), Sync.Outcome.Done(0, 10, false), Sync.Outcome.NotInList, Sync.Outcome.TooLarge(61_000), Sync.Outcome.Stopped("x"),
    )

    private fun checkGroup(name: String, ids: List<Int>, distinct: Boolean = true) {
        for (id in ids) {
            val e = en.getString(id)
            val i = it.getString(id)
            assertTrue("$name: empty English text", e.isNotBlank())
            assertTrue("$name: empty Italian text", i.isNotBlank())
            assertNotEquals("$name: Italian equals English for ${en.resources.getResourceEntryName(id)}", e, i)
            assertEquals("$name: placeholders differ in ${en.resources.getResourceEntryName(id)}", e.count { c -> c == '%' }, i.count { c -> c == '%' })
            assertTrue("$name: dash in ${en.resources.getResourceEntryName(id)}", !e.contains('—') && !e.contains('–') && !i.contains('—') && !i.contains('–'))
        }
        if (distinct) assertEquals("$name: two values share a text", ids.size, ids.toSet().size)
    }

    @Test
    fun `every sharing refusal has its own text in both languages`() {
        checkGroup("SharingRefusal", refusals.map { it.notice().res }, distinct = false)
        // RosterFull, AlreadyMember and NoBundle of the Welcome builder say the same as ListFull, AlreadyMember and NoBundle: the only repeats.
        val ids = refusals.map { it.notice().res }
        assertEquals(3, ids.size - ids.toSet().size)
        assertEquals(1, ids.count { it == SharingRefusal.CounterLimit.notice().res })
    }

    @Test
    fun `every sync outcome has a text, or none when it went well`() {
        assertEquals(null, Sync.Outcome.Done(2, 10, true).notice())
        checkGroup("Outcome", outcomes.map { it.notice()!!.res })
    }

    @Test
    fun `every removal refusal has its own text`() = checkGroup("RemoveRefusal", RemoveRefusal.values().map { it.textRes() })

    @Test
    fun `leave, delete, relay change and relay status have their texts`() {
        checkGroup("LeaveResult", LeaveResult.values().mapNotNull { it.textRes() }, distinct = false)
        assertEquals(null, LeaveResult.LEFT.textRes())
        checkGroup("DeleteResult", DeleteResult.values().mapNotNull { it.textRes() }, distinct = false)
        assertEquals(null, DeleteResult.DELETED_CREATOR.textRes())
        checkGroup("RelayChange", RelayChange.values().mapNotNull { it.textRes() }, distinct = false)
        checkGroup("PublishStatus", (PublishStatus.values().toList() + null).map { it.textRes() })
    }

    @Test
    fun `a name that comes from outside is cleaned before it is put in a text`() {
        val n = Notice.named(app.grocerylist.R.string.share_approved, "Ana\uD800")
        assertEquals("Ana\uFFFD", n.arg)
    }
}
