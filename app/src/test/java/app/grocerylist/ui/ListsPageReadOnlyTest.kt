package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Lists page: a row is read-only exactly when its key is missing on this phone. */
@RunWith(RobolectricTestRunner::class)
class ListsPageReadOnlyTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun showPage() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
                AppTheme { ListsPage(lists, settings, onNavigate = {}) }
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Garden")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    @Test
    fun `only the list whose key is missing on this phone is marked read-only`() {
        runBlocking { lists.create("Weekend", emptyList()) }
        val keysWithWeekend = file!!.copyOf()
        runBlocking { lists.create("Garden", emptyList()) }
        // Garden's key is lost: the key file goes back to the state before Garden was created.
        file = keysWithWeekend
        showPage()
        rule.onAllNodes(hasClickAction() and hasText("Garden") and hasText("Read-only on this phone"))
            .assertCountEquals(1)
        rule.onAllNodes(hasClickAction() and hasText("Weekend") and hasText("Read-only on this phone"))
            .assertCountEquals(0)
    }
}
