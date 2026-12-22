package app.grocerylist.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/**
 * A normal member tries creator rights through the calls. A changed app can write anything into its own state; that is
 * accepted, so no test here asks the merge to refuse it.
 */
@RunWith(RobolectricTestRunner::class)
class AttackMemberTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(81))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 81) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun aMemberCannotRemoveSomebody() = runBlocking {
        val member = c.phones[1]
        val r = Remove(member.store, member.keys, member.sync, { ATTACK_NOW }).remove(c.listId, c.phones[2].hex, emptySet(), emptySet(), emptyList())
        assertEquals(Remove.Made.Refused(RemoveRefusal.NOT_CREATOR), r)
    }

    @Test
    fun aMemberCannotCloseAnInvitationThroughTheCloseCall() = runBlocking {
        val creator = c.creatorPhone
        val member = c.phones[1]
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        member.sync.round(c.listId, emptyList())
        val r = Invitations(member.store, member.keys, member.sync, { ATTACK_NOW }).close(c.listId, made.id, emptyList())
        assertTrue("a member's close call is refused: $r", r is Invitations.Closed.Refused)
    }
}
