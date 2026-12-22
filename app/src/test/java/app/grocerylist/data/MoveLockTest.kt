package app.grocerylist.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Derive
import app.grocerylist.messages.Fixture
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addRelay
import app.grocerylist.shared.renameList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The lock of a list that moves to a new phone (sharing B4): stored in the database, refused for edits. */
@RunWith(RobolectricTestRunner::class)
class MoveLockTest {
    private lateinit var db: AppDatabase
    private lateinit var store: ListStore
    private val creator = Fixture.key(1)
    private val nonce = Fixture.nonce(4)
    private val listId16: ByteArray = Fixture.listId(creator, nonce)
    private val listId: String = Derive.listIdToken(listId16)
    private val otherId16: ByteArray = Fixture.listId(creator, Fixture.nonce(9))
    private val otherId: String = Derive.listIdToken(otherId16)

    @Before
    fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        store = ListStore(db)
        runBlocking {
            store.createList(Fixture.state(listId16, creator), local(listId, nonce))
            store.createList(Fixture.state(otherId16, creator), local(otherId, Fixture.nonce(9)))
        }
    }

    private fun local(id: String, n: ByteArray): LocalList = LocalList(
        listId = id,
        creatorPub = Hex.encode(creator.publicKey),
        nonce = Base64Text.encodeUrl(n),
        ownMemberPub = Hex.encode(creator.publicKey),
        epoch = 0,
        state = LocalState.NORMAL,
    )

    @After
    fun tearDown() = db.close()

    @Test
    fun lockRefusesEditsAndASecondLock() = runBlocking {
        val before = store.read(listId)!!.name.value
        assertTrue(store.lockForMove(listOf(listId)))
        assertEquals(LocalState.MOVING, store.local(listId)!!.state)
        // A second move is refused, and nothing is written by the refused call.
        assertFalse(store.lockForMove(listOf(listId)))
        try {
            store.update(listId) { s -> renameList(s, Hex.encode(creator.publicKey), "New name").let { (it as Outcome.Done).state } }
            fail("an edit to a moving list must be refused")
        } catch (e: ListLocked) {
            // expected
        }
        assertEquals(before, store.read(listId)!!.name.value)
        // The lock is a record, not a flag in memory: it is still there when the store is opened again.
        assertEquals(LocalState.MOVING, ListStore(db).local(listId)!!.state)
    }

    @Test
    fun unlockAndUnmovedListsKeepEditing() = runBlocking {
        assertTrue(store.lockForMove(listOf(listId)))
        store.changeLocals(listOf(listId)) { it.copy(state = LocalState.NORMAL) }
        val relay = store.update(listId) { s -> addRelay(s, Hex.encode(creator.publicKey), "relay.example").let { (it as Outcome.Done).state } }
        assertTrue(relay.relays.contains("relay.example"))
        // A list that was not locked is never touched by a lock of another list.
        assertEquals(LocalState.NORMAL, store.local(otherId)!!.state)
    }

    @Test
    fun lockOfAMissingListWritesNothing() = runBlocking {
        assertFalse(store.lockForMove(listOf(listId, "no-such-list")))
        assertEquals(LocalState.NORMAL, store.local(otherId)!!.state)
        assertEquals(LocalState.NORMAL, store.local(listId)!!.state)
    }
}
