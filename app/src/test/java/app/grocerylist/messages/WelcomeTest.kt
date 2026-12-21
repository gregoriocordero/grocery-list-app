package app.grocerylist.messages

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nip44
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.shared.AddRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.charset.StandardCharsets.UTF_8

@RunWith(RobolectricTestRunner::class)
class WelcomeTest {
    private val alice = Fixture.key(1)
    private val bob = Fixture.key(2)
    private val carol = Fixture.key(3)
    private val dan = Fixture.key(4)
    private val erin = Fixture.key(5)
    private val nonce = ByteArray(16) { 7 }
    private val listId = Fixture.listId(alice, nonce)
    private val j = Fixture.joinKey(9)
    private val k0 = ByteArray(32) { 11 }
    private val relays = listOf("nos.lol", "relay.damus.io")

    private fun addOf(approver: KeyPair, member: KeyPair, name: String, inv: Int, lid: ByteArray = listId, epoch: Long = 0): AddRecord {
        val sig = Derive.addSignature(approver.secret, lid, epoch, member.publicKey, Fixture.inv(inv), name, Fixture.rnd(inv.toLong()))
        return AddRecord(Fixture.hex(member), name, Fixture.hex(approver), Hex.encode(sig), Fixture.inv(inv))
    }

    private fun rosterAt0(vararg adds: AddRecord) =
        Roster.compute(listId, 0, Fixture.hex(alice), "Ana", null, adds.toList())

    private fun approve(
        approver: KeyPair, joiner: KeyPair, roster: Roster.Result, epoch: Long = 0, bundle: NostrEvent? = null,
        name: String = "Bob", inv: String = Fixture.inv(1), rel: List<String> = relays, k: ByteArray = k0,
    ): Welcome.Made = Welcome.approve(
        approver, joiner.publicKey, name, j, inv, listId, epoch, k, alice.publicKey, nonce, roster, bundle, rel,
        Fixture.NOW, Fixture.rnd(),
    )

    private fun open(e: NostrEvent, me: KeyPair, lid: ByteArray = listId, jk: ByteArray = j): Welcome.Opened =
        Welcome.open(e, jk, lid, me)

    private fun reason(r: Welcome.Opened) = (r as Welcome.Opened.Ignored).reason

    @Test
    fun epochZeroRoundTrip() {
        val made = approve(alice, bob, rosterAt0()) as Welcome.Made.Ok
        val joined = (open(made.event, bob) as Welcome.Opened.Ok).joined
        assertTrue(k0.contentEquals(joined.key))
        assertEquals(0L, joined.epoch)
        assertEquals(setOf(Fixture.hex(alice), Fixture.hex(bob)), joined.roster.members.keys)
        assertEquals(Fixture.hex(alice), joined.roster.members[Fixture.hex(bob)]!!.addedBy)
        assertEquals(relays, joined.relays)
    }

    @Test
    fun chainThroughAnApproverWorks() {
        val aliceAddsCarol = addOf(alice, carol, "Carol", 2)
        val r = rosterAt0(aliceAddsCarol)
        val made = approve(carol, bob, r) as Welcome.Made.Ok
        val joined = (open(made.event, bob) as Welcome.Opened.Ok).joined
        assertEquals(setOf(Fixture.hex(alice), Fixture.hex(carol), Fixture.hex(bob)), joined.roster.members.keys)
    }

    @Test
    fun approvalRefusals() {
        val full = rosterAt0(addOf(alice, bob, "B", 2), addOf(alice, carol, "C", 3), addOf(alice, dan, "D", 4),
            addOf(alice, erin, "E", 5), addOf(alice, Fixture.key(6), "F", 6), addOf(alice, Fixture.key(7), "G", 7),
            addOf(alice, Fixture.key(8), "H", 8))
        assertEquals(8, full.members.size)
        assertEquals(Welcome.Refusal.RosterFull, (approve(alice, dan, full) as Welcome.Made.Refused).reason)
        assertEquals(Welcome.Refusal.NotInRoster, (approve(dan, bob, rosterAt0()) as Welcome.Made.Refused).reason)
        assertEquals(Welcome.Refusal.AlreadyMember, (approve(alice, alice, rosterAt0()) as Welcome.Made.Refused).reason)
        assertEquals(Welcome.Refusal.BadRelays, (approve(alice, bob, rosterAt0(), rel = listOf("NOS.LOL")) as Welcome.Made.Refused).reason)
        assertEquals(Welcome.Refusal.BadName, (approve(alice, bob, rosterAt0(), name = " ") as Welcome.Made.Refused).reason)
        assertEquals(Welcome.Refusal.NoBundle, (approve(alice, bob, rosterAt0(), epoch = 1) as Welcome.Made.Refused).reason)
    }

    @Test
    fun wrongListOrRecipientOrJoinKey() {
        val e = (approve(alice, bob, rosterAt0()) as Welcome.Made.Ok).event
        assertEquals(Welcome.Reason.WrongList, reason(open(e, bob, lid = Fixture.listId(carol))))
        assertEquals(Welcome.Reason.WrongRecipient, reason(open(e, carol)))
        assertEquals(Welcome.Reason.WrongRecipient, reason(open(e, bob, jk = Fixture.joinKey(10))))
    }

    @Test
    fun wrongPurposeAndWrongCreatorHash() {
        assertEquals(Welcome.Reason.WrongPurpose, reason(open(forged(purpose = "roster"), bob)))
        assertEquals(Welcome.Reason.WrongCreator, reason(open(forged(nonce = ByteArray(16) { 9 }), bob)))
    }

    @Test
    fun removedApproverIsUnknown() {
        // Dan was removed at epoch 1: the bundle roster is Alice and Bob. Dan signs an add for Erin.
        val bundleEvent = Bundle.make(alice, listId, 1, k0, listOf(member(alice, "Ana", null), member(bob, "Bob", Fixture.hex(alice))), emptyList(), Fixture.NOW, Fixture.rnd())
        val add = addOf(dan, erin, "Erin", 1, epoch = 1)
        val e = forged(joiner = erin, approver = dan, epoch = 1, bundle = Nostr.toJson(bundleEvent), chain = emptyList(), add = add)
        assertEquals(Welcome.Reason.UnknownApprover, reason(open(e, erin)))
    }

    @Test
    fun addForAnotherListOrEpochIsBadAdd() {
        val otherList = addOf(alice, bob, "Bob", 1, lid = Fixture.listId(carol))
        assertEquals(Welcome.Reason.BadAdd, reason(open(forged(add = otherList), bob)))
        val oldEpoch = addOf(alice, bob, "Bob", 1, epoch = 0)
        val bundleEvent = Bundle.make(alice, listId, 1, k0, listOf(member(alice, "Ana", null)), emptyList(), Fixture.NOW, Fixture.rnd())
        assertEquals(Welcome.Reason.BadAdd, reason(open(forged(epoch = 1, bundle = Nostr.toJson(bundleEvent), add = oldEpoch), bob)))
    }

    @Test
    fun bundleFromAMemberIsRefused() {
        val fakeBundle = Bundle.make(bob, listId, 1, k0, listOf(member(alice, "Ana", null), member(bob, "Bob", null)), emptyList(), Fixture.NOW, Fixture.rnd())
        val e = forged(epoch = 1, bundle = Nostr.toJson(fakeBundle), add = addOf(alice, bob, "Bob", 1, epoch = 1))
        assertEquals(Welcome.Reason.BundleNotFromCreator, reason(open(e, bob)))
    }

    @Test
    fun wrongKeyBytesAreBadKey() {
        val e = forged(key = ByteArray(31))
        assertEquals(Welcome.Reason.BadKey, reason(open(e, bob)))
    }

    private fun member(k: KeyPair, name: String, by: String?) = Roster.Member(Fixture.hex(k), name, by)

    /** A Welcome written by hand; any field can be changed. Defaults are the honest values for Alice adding Bob at epoch 0. */
    private fun forged(
        purpose: String = "welcome",
        joiner: KeyPair = bob,
        approver: KeyPair = alice,
        nonce: ByteArray = this.nonce,
        epoch: Long = 0,
        key: ByteArray = k0,
        bundle: String? = null,
        chain: List<AddRecord> = emptyList(),
        add: AddRecord = addOf(approver, joiner, "Bob", 1, epoch = epoch),
    ): NostrEvent {
        val plain = JSONObject()
            .put("purpose", purpose)
            .put("listId", Derive.listIdToken(listId))
            .put("epoch", epoch)
            .put("key", Hex.encode(key))
            .put("creatorPub", Fixture.hex(alice))
            .put("nonce", Base64Text.encodeUrl(nonce))
            .put("bundle", bundle ?: JSONObject.NULL)
            .put("chain", JSONArray(chain.map { listOf(it.member, it.name, it.approver, it.signature, it.invitation) }))
            .put("add", JSONArray(listOf(add.member, add.name, add.approver, add.signature, add.invitation)))
            .put("relays", JSONArray(relays))
            .toString()
        return Welcome.forge(approver, joiner.publicKey, j, plain, Fixture.NOW, Fixture.rnd())
    }
}
