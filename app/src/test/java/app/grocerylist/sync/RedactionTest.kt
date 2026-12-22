package app.grocerylist.sync

import app.grocerylist.crypto.SecretKey
import app.grocerylist.data.AddRow
import app.grocerylist.data.InvitationRow
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Bundle
import app.grocerylist.messages.JoinRequest
import app.grocerylist.messages.KeyData
import app.grocerylist.messages.Link
import app.grocerylist.messages.ListKeys
import app.grocerylist.messages.Move
import app.grocerylist.messages.MoveSlot
import app.grocerylist.messages.PendingJoin
import app.grocerylist.messages.Roster
import app.grocerylist.messages.Welcome
import app.grocerylist.shared.AddRecord
import app.grocerylist.shared.Field
import app.grocerylist.shared.Invitation
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Stamp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** No toString of a class that holds a key, an invitation secret, a code or a person's name shows its content. */
class RedactionTest {
    private val name = "Zelda Quux"
    private val secret = "QmFkU2VjcmV0VmFsdWUyMjI"
    private val code = "K7MQ-3TFA-9PXD-2RVH"
    private val keyBytes = ByteArray(32) { 0x5A }
    private val keyHex = "5a5a5a5a"

    @Test
    fun noSampleOfASecretClassPrintsItsSecretNameOrCode() {
        val key = SecretKey.fromBytes(keyBytes)!!
        val stamp = Stamp(0, "aa".repeat(32))
        val roster = Roster.compute(ByteArray(16) { 1 }, 0, "aa".repeat(32), null, null, emptyList())
        val add = AddRecord("bb".repeat(32), name, "cc".repeat(32), "dd".repeat(64), "ABCD1234")
        val samples: List<Any> = listOf(
            Invitation("ABCD1234", secret, 1, false, false),
            add,
            ListState(
                id = "LIST", hi = 0, name = Field(stamp, "Groceries"), creatorName = Field(stamp, name),
                categories = emptyMap(), items = emptyMap(), deletedItems = emptySet(), adds = setOf(add),
                invitations = mapOf("ABCD1234" to Invitation("ABCD1234", secret, 1, false, false)), relays = setOf("relay-a.example"),
            ),
            JoinRequest.Request("bb".repeat(32), name, 1),
            Welcome.Joined(keyBytes, 0, "aa".repeat(32), ByteArray(16) { 2 }, roster, listOf("relay-a.example"), null),
            Link(ByteArray(16) { 1 }, keyBytes, 1, listOf("relay-a.example")),
            ListKeys(keyBytes, 0, mapOf(0L to keyBytes)),
            PendingJoin(keyBytes, 1, listOf("relay-a.example"), keyBytes, name, 1, "{}"),
            KeyData(emptyMap(), MoveSlot.Ephemeral(keyBytes), mapOf("L" to PendingJoin(keyBytes, 1, emptyList(), keyBytes, name, 1, "{}"))),
            Roster.Member("bb".repeat(32), name, null),
            PendingRequest("ABCD1234", "bb".repeat(32), name, 5),
            MemberRow("bb".repeat(32), name, false, null, null, false),
            Move.Entry(ByteArray(16) { 1 }, key, keyBytes, 0, keyBytes, ByteArray(16) { 3 }),
            Move.Made(emptyList(), code, emptyList(), listOf(keyBytes)),
            JoinState.Waiting(code, 1, "LIST"),
            MoveOut.Status.Waiting(code, 1),
            MoveOut.Started.Shown(code, emptyList(), true),
            Invitations.Made.Ok("ABCD1234", "https://example.invalid/join#v1.$secret", Sync.Outcome.Stopped("no relay")),
            Bundle.Opened.Member(0, keyBytes, roster.members.values.toList()),
            AddRow("LIST", "bb".repeat(32), name, "cc".repeat(32), "ABCD1234", "dd".repeat(64)),
            InvitationRow("LIST", "ABCD1234", secret, 1, false, false),
            LocalList("LIST", "aa".repeat(32), "AAAAAAAAAAAAAAAAAAAAAA", "bb".repeat(32), 0, LocalState.MOVING, moveCode = code),
        )
        for (x in samples) {
            val text = x.toString()
            for (secretText in listOf(name, secret, code, keyHex)) {
                assertFalse("${x::class.simpleName} prints $secretText: $text", text.contains(secretText))
            }
        }
        assertTrue(samples.size >= 20)
    }
}
