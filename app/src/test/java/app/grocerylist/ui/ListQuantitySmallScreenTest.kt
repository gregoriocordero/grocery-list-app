package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.activity.ComponentActivity
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CreateResult
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Ids
import app.grocerylist.shared.addItem
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.typeStock
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The List page at 320 dp with font scale 2: a long name and "100/100" both shown, rows and tick keep their size. Invented names only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp")
class ListQuantitySmallScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""
    private val name = "Organic oat drink with extra calcium and a vanilla flavour"

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
        settings.inventoryOn = true
        listId = runBlocking { (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId }
        runBlocking {
            val st = lists.store.read(listId)!!
            val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
            lists.edit(listId) { s, key -> addItem(s, key, id, visibleCategories(s).single(), name) }
            lists.edit(listId) { s, key -> setBuyQty(s, key, id, 100L) }
            lists.edit(listId) { s, key -> typeStock(s, key, id, 100L) }
        }
    }

    @After
    fun tearDown() = rule.closeAfterPage(db)

    @Test
    fun `a long name and 100 over 100 are both shown, and the row and the tick keep their size`() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) }
            }
        }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        val minimum = 48f * rule.density.density
        val row = 56f * rule.density.density
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot

        rule.onNode(hasText(name), useUnmergedTree = true).assertIsDisplayed()
        val number = rule.onNode(hasContentDescription("100 to buy, 100 in stock"), useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("number outside the screen: $number", number.right <= root.right && number.left >= root.left)

        val rowBox = rule.onNodeWithText(name).fetchSemanticsNode().boundsInRoot
        assertTrue("row too low: ${rowBox.height}", rowBox.height >= row)

        val tick = rule.onNodeWithContentDescription("Bought: $name").fetchSemanticsNode().boundsInRoot
        assertTrue("tick too small: ${tick.width} x ${tick.height}", tick.width >= minimum && tick.height >= minimum)
    }
}
