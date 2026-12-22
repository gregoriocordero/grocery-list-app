package app.grocerylist.messages

import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Nostr
import app.grocerylist.shared.AddRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BundleTest {
    private val alice = Fixture.key(1)
    private val bob = Fixture.key(2)
    private val carol = Fixture.key(3)
    private val dan = Fixture.key(4)
    private val dave = Fixture.key(5)
    private val listId = Fixture.listId(alice)
    private val k1 = ByteArray(32) { (it * 3 + 1).toByte() }
    private val members = listOf(
        Roster.Member(Fixture.hex(alice), "Ana", null),
        Roster.Member(Fixture.hex(bob), "Bob", Fixture.hex(alice)),
    )

    private fun bundle(createdAt: Long = Fixture.NOW, m: List<Roster.Member> = members) =
        Bundle.make(alice, listId, 1, k1, m, createdAt, Fixture.rnd())

    @Test
    fun memberGetsKeyAndRoster() {
        val r = Bundle.open(bundle(), Fixture.hex(alice), listId, 0, bob) as Bundle.Opened.Member
        assertEquals(1L, r.epoch)
        assertTrue(k1.contentEquals(r.key))
        assertEquals(members.map { it.key }.sorted(), r.roster.map { it.key })
    }

    @Test
    fun removedPersonIsNotInTheNewList() {
        assertEquals(Bundle.Opened.NotInList, Bundle.open(bundle(), Fixture.hex(alice), listId, 0, carol))
    }

    @Test
    fun notNewerIsIgnored() {
        assertEquals(Bundle.Opened.Ignored(Bundle.Reason.NotNewer), Bundle.open(bundle(), Fixture.hex(alice), listId, 1, bob))
    }

    @Test
    fun bundleFromAMemberIsNotFromTheCreator() {
        val fake = Bundle.make(bob, listId, 1, k1, members + Roster.Member(Fixture.hex(bob), "Bob", null), Fixture.NOW, Fixture.rnd())
        assertEquals(Bundle.Opened.Ignored(Bundle.Reason.NotFromCreator), Bundle.open(fake, Fixture.hex(alice), listId, 0, carol))
        assertNull(Bundle.epochOf(fake, Fixture.hex(alice), listId))
    }

    @Test
    fun otherListIsWrongD() {
        val other = Fixture.listId(dave)
        assertEquals(Bundle.Opened.Ignored(Bundle.Reason.WrongD), Bundle.open(bundle(), Fixture.hex(alice), other, 0, bob))
    }

    @Test
    fun theEpochIsReadWithoutAnyKey() {
        assertEquals(1L, Bundle.epochOf(bundle(), Fixture.hex(alice), listId))
        assertNull(Bundle.epochOf(bundle(), Fixture.hex(bob), listId))
    }

    @Test
    fun aBundleThatStillListsCancelledIdsIsMalformed() {
        val e = bundle()
        val body = JSONObject(e.content).put("cancelled", JSONArray())
        val forged = Nostr.sign(alice.secret, e.createdAt, GROCERY_KIND, e.tags, body.toString(), Fixture.rnd())
        assertEquals(Bundle.Opened.Ignored(Bundle.Reason.Malformed), Bundle.open(forged, Fixture.hex(alice), listId, 0, bob))
    }

    @Test
    fun retryWithTheSameKeyNeedsALaterCreatedAt() {
        val first = bundle(createdAt = Fixture.NOW)
        val again = Bundle.make(alice, listId, 1, k1, members, nextCreatedAt(Fixture.NOW, first.createdAt), Fixture.rnd())
        assertTrue(again.createdAt > first.createdAt)
        assertEquals(first.tags, again.tags)
        assertEquals(101L, nextCreatedAt(100, 100))
        assertEquals(100L, nextCreatedAt(100, 50))
        assertEquals(100L, nextCreatedAt(100, null))
    }

    @Test
    fun removalWithAndWithoutKeeping() {
        val adds = listOf(add(alice, carol, "Carol", 1), add(carol, dan, "Dan", 2))
        val r = Roster.compute(listId, 0, Fixture.hex(alice), "Ana", null, adds)
        val without = Roster.afterRemoval(r, Fixture.hex(carol), keepAddedBy = false)!!
        val kept = Roster.afterRemoval(r, Fixture.hex(carol), keepAddedBy = true)!!
        assertEquals(listOf(Fixture.hex(alice)), without.map { it.key })
        assertEquals(listOf(Fixture.hex(alice), Fixture.hex(dan)), kept.map { it.key })
        // the bundle for each case carries exactly those people
        val b = Bundle.make(alice, listId, 1, k1, kept, Fixture.NOW, Fixture.rnd())
        val read = Bundle.open(b, Fixture.hex(alice), listId, 0, dan) as Bundle.Opened.Member
        assertEquals(kept.map { it.key }.sorted(), read.roster.map { it.key })
        assertEquals(Bundle.Opened.NotInList, Bundle.open(Bundle.make(alice, listId, 1, k1, without, Fixture.NOW, Fixture.rnd()), Fixture.hex(alice), listId, 0, dan))
    }

    @Test
    fun aCreatorCannotBeRemovedAndTheRosterKeepsHer() {
        val r = Roster.compute(listId, 0, Fixture.hex(alice), "Ana", null, emptyList())
        assertEquals(null, Roster.afterRemoval(r, Fixture.hex(alice), keepAddedBy = true))
    }

    private fun add(approver: app.grocerylist.crypto.KeyPair, member: app.grocerylist.crypto.KeyPair, name: String, n: Int): AddRecord {
        val sig = app.grocerylist.crypto.Derive.addSignature(approver.secret, listId, 0, member.publicKey, Fixture.inv(n), name, Fixture.rnd(n.toLong()))
        return AddRecord(Fixture.hex(member), name, Fixture.hex(approver), Hex.encode(sig), Fixture.inv(n))
    }
}
