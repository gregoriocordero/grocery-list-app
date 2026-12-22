package app.grocerylist.data

import androidx.test.core.app.ApplicationProvider
import app.grocerylist.relay.DefaultRelays
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The phone's own relays: defaults, add, remove, reset, the rules and the limit of 8. Invented hosts only. */
@RunWith(RobolectricTestRunner::class)
class PhoneSettingsRelaysTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun startsWithTheDefaults() {
        assertEquals(DefaultRelays.hosts(), PhoneSettings(context).relays())
    }

    @Test fun anAddedRelaySurvivesANewInstance() {
        assertEquals(RelayChange.ADDED, kotlinx.coroutines.runBlocking { PhoneSettings(context).addRelay("Relay.Example.org") })
        assertTrue(PhoneSettings(context).relays().contains("relay.example.org"))
    }

    @Test fun badAddressesAreRefusedAndChangeNothing() {
        val s = PhoneSettings(context)
        val before = s.relays()
        for (h in listOf("10.0.2.2", "localhost", "http://a.example.org", "a.example.org/path", "a.example.org:8080", "a_b.example.org", "")) {
            assertEquals(h, RelayChange.NOT_A_RELAY, kotlinx.coroutines.runBlocking { s.addRelay(h) })
        }
        assertEquals(before, s.relays())
    }

    @Test fun aSecondCopyIsAlreadyThere() {
        val s = PhoneSettings(context)
        assertEquals(RelayChange.ALREADY_THERE, kotlinx.coroutines.runBlocking { s.addRelay(DefaultRelays.hosts()[1].uppercase()) })
        assertEquals(DefaultRelays.hosts(), s.relays())
    }

    @Test fun atMostEightRelays() {
        val s = PhoneSettings(context)
        assertEquals(RelayChange.ADDED, kotlinx.coroutines.runBlocking { s.addRelay("r5.example.org") })
        assertEquals(RelayChange.ADDED, kotlinx.coroutines.runBlocking { s.addRelay("r6.example.org") })
        assertEquals(RelayChange.ADDED, kotlinx.coroutines.runBlocking { s.addRelay("r7.example.org") })
        assertEquals(RelayChange.ADDED, kotlinx.coroutines.runBlocking { s.addRelay("r8.example.org") })
        assertEquals(8, s.relays().size)
        assertEquals(RelayChange.FULL, kotlinx.coroutines.runBlocking { s.addRelay("r9.example.org") })
        assertEquals(8, s.relays().size)
    }

    @Test fun removeAndResetAreKept() {
        val s = PhoneSettings(context)
        kotlinx.coroutines.runBlocking { s.removeRelay("nos.lol") }
        assertFalse(PhoneSettings(context).relays().contains("nos.lol"))
        kotlinx.coroutines.runBlocking { s.resetRelays() }
        assertEquals(DefaultRelays.hosts(), PhoneSettings(context).relays())
    }

    // Two changes at once (two taps) must both count: the read and the write are one step.
    @Test fun twoRemovalsAtOnceLoseNone() = runBlocking {
        val s = PhoneSettings(context)
        repeat(30) {
            s.resetRelays()
            val (a, b) = DefaultRelays.hosts().take(2)
            listOf(a, b).map { async(Dispatchers.Default) { s.removeRelay(it) } }.awaitAll()
            assertEquals(DefaultRelays.hosts() - listOf(a, b), s.relays())
        }
    }

    @Test fun twoAddsAtOnceLoseNone() = runBlocking {
        val s = PhoneSettings(context)
        repeat(30) {
            s.resetRelays()
            val results = listOf("x1.example.org", "x2.example.org").map { async(Dispatchers.Default) { s.addRelay(it) } }.awaitAll()
            assertEquals(listOf(RelayChange.ADDED, RelayChange.ADDED), results)
            // Two adds at once may come in either order; both must be there.
            assertEquals((DefaultRelays.hosts() + listOf("x1.example.org", "x2.example.org")).sorted(), s.relays().sorted())
        }
    }

    @Test fun aDoubleTapOnAddAddsOnceAndTheSecondSaysAlreadyThere() = runBlocking {
        val s = PhoneSettings(context)
        repeat(30) {
            s.resetRelays()
            val results = List(2) { async(Dispatchers.Default) { s.addRelay("x3.example.org") } }.awaitAll()
            assertEquals(listOf(RelayChange.ADDED, RelayChange.ALREADY_THERE), results.sorted())
            assertEquals(DefaultRelays.hosts() + "x3.example.org", s.relays())
        }
    }

    /** A phone whose commit fails (a full disk): the stored value stays the old one. */
    private class FailingPrefs(private val inner: android.content.SharedPreferences, var fail: Boolean = false) : android.content.SharedPreferences by inner {
        override fun edit(): android.content.SharedPreferences.Editor {
            val e = inner.edit()
            return object : android.content.SharedPreferences.Editor by e {
                override fun commit(): Boolean { if (fail) { e.clear(); return false }; return e.commit() }
            }
        }
    }

    private fun failing(): Pair<PhoneSettings, FailingPrefs> {
        val prefs = FailingPrefs(context.getSharedPreferences("relays-full-disk", android.content.Context.MODE_PRIVATE))
        return PhoneSettings(context, prefs) to prefs
    }

    @Test fun addOnAFullDiskIsToldAndKeepsTheOldList() = kotlinx.coroutines.runBlocking {
        val (s, prefs) = failing()
        prefs.fail = true
        assertEquals(RelayChange.SAVE_FAILED, s.addRelay("relay.example.org"))
        assertEquals(DefaultRelays.hosts(), s.relays())
    }

    @Test fun removeOnAFullDiskIsToldAndKeepsTheOldList() = kotlinx.coroutines.runBlocking {
        val (s, prefs) = failing()
        assertEquals(RelayChange.ADDED, s.addRelay("relay.example.org"))
        val before = s.relays()
        prefs.fail = true
        assertFalse(s.removeRelay("relay.example.org"))
        assertEquals(before, s.relays())
    }

    @Test fun resetOnAFullDiskIsToldAndKeepsTheSavedList() = kotlinx.coroutines.runBlocking {
        val (s, prefs) = failing()
        assertEquals(RelayChange.ADDED, s.addRelay("relay.example.org"))
        val before = s.relays()
        prefs.fail = true
        assertFalse(s.resetRelays())
        assertEquals(before, s.relays())
    }
}
