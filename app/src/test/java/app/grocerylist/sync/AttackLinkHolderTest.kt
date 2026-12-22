package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Nip44
import app.grocerylist.crypto.Nostr
import app.grocerylist.messages.ClosedNotice
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.LinkResult
import app.grocerylist.shared.AddRecord
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Somebody with the invitation link only (holds J, no member key) forges a notice or a Welcome. */
@RunWith(RobolectricTestRunner::class)
class AttackLinkHolderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(91))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 91) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun aNoticeSignedByAStrangerDoesNotCloseTheInvitation() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val link = (InviteLink.parse(made.link, ATTACK_NOW) as LinkResult.Ok).link
        val attacker = c.keyOf(c.secretOf(92))
        val fake = ClosedNotice.make(attacker, c.nonce, link.joinKey, ATTACK_NOW, c.rnd)
        c.urls.forEach { relays.relay(it).publish(fake) }

        val joiner = c.freshPhone(tmp.root, relays, 93)
        val state = Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Dana", emptyList())
        assertFalse("a stranger's notice closed the invitation: $state", state is JoinState.NoLongerValid)
    }

    /** A Welcome signed by a key that is not in the roster: the joiner's check must refuse it. */
    @Test
    fun aWelcomeFromAStrangerIsNotAccepted() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val link = (InviteLink.parse(made.link, ATTACK_NOW) as LinkResult.Ok).link
        val joiner = c.freshPhone(tmp.root, relays, 94)
        Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Dana", emptyList())
        val pub = joiner.pendingKeyPair(c.listId).publicKey

        val attacker = c.keyOf(c.secretOf(95))
        val add = AddRecord(
            Hex.encode(pub), "Dana", Hex.encode(attacker.publicKey),
            Hex.encode(Derive.addSignature(attacker.secret, c.listId16, 0L, pub, made.id, "Dana", c.rnd)), made.id,
        )
        val plain = JSONObject()
            .put("purpose", "welcome").put("listId", c.listId).put("epoch", 0)
            .put("key", Hex.encode(c.k0)).put("creatorPub", Hex.encode(c.creator.publicKey))
            .put("nonce", Base64Text.encodeUrl(c.nonce)).put("bundle", JSONObject.NULL)
            .put("chain", JSONArray())
            .put("add", JSONArray(listOf(add.member, add.name, add.approver, add.signature, add.invitation)))
            .put("relays", JSONArray(c.hosts))
            .toString().toByteArray(Charsets.UTF_8)
        val conv = Nip44.conversationKey(attacker.secret, pub)!!
        val welcome = Nostr.sign(
            attacker.secret, ATTACK_NOW, GROCERY_KIND,
            listOf(listOf("d", Derive.dWelcome(link.joinKey, pub))), Nip44.encrypt(plain, conv, c.rnd), c.rnd,
        )
        c.urls.forEach { relays.relay(it).publish(welcome) }

        val state = Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).check(c.listId, emptyList())
        assertFalse("a Welcome from a stranger was accepted: $state", state is JoinState.Joined)
    }
}
