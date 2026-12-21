package app.grocerylist.shared

import app.grocerylist.shared.Lists.ALICE
import app.grocerylist.shared.Lists.done
import app.grocerylist.shared.Lists.empty
import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Text from a person: lone surrogates become U+FFFD before they enter a state; a valid emoji stays. */
@RunWith(RobolectricTestRunner::class)
class TextTest {
    private val high = "\uD83C"          // lone high surrogate (half of an emoji)
    private val low = "\uDF4E"           // lone low surrogate
    private val apple = "\uD83C\uDF4E"   // valid pair: U+1F34E, red apple

    @Test
    fun loneSurrogatesBecomeReplacementAndAValidEmojiStays() {
        assertEquals("a\uFFFDb", safeText("a${high}b"))
        assertEquals("a\uFFFDb", safeText("a${low}b"))
        assertEquals("\uFFFD\uFFFD", safeText(low + high))
        assertEquals("x$apple y", safeText("x$apple y"))
        assertEquals("plain", safeText("plain"))
        assertEquals("$apple\uFFFD", safeText(apple + high))
    }

    @Test
    fun everyPersonTextIsSanitisedAndTheStateEncodesAndDecodes() {
        var s = empty().withCategory(ALICE, "CAT00001", "Frui${high}t")
            .withItem(ALICE, "APP00001", "CAT00001", "Apple$low")
        s = done(renameList(s, ALICE, "Shop${high}"))
        s = done(setCreatorName(s, ALICE, "An${low}a"))
        s = done(renameItem(s, ALICE, "APP00001", "Apple $apple$high"))
        s = done(setUnit(s, ALICE, "APP00001", "k${high}g"))
        assertEquals("Shop\uFFFD", s.name.value)
        assertEquals("An\uFFFDa", s.creatorName.value)
        assertEquals("Apple $apple\uFFFD", s.items.getValue("APP00001").name.value)
        assertEquals("k\uFFFDg", s.items.getValue("APP00001").unit.value)
        assertEquals("Frui\uFFFDt", s.categories.getValue("CAT00001").name.value)
        val bytes = ListCodec.encode(s)
        assertEquals(s, (ListCodec.decode(bytes) as Decoded.Ok).state)
    }

    @Test
    fun addCategoryAndAddItemSanitiseToo() {
        val s = done(addCategory(empty(), ALICE, "CAT00001", "Bad${high}"))
        val t = done(addItem(s, ALICE, "APP00001", "CAT00001", "Bad${low}"))
        assertEquals("Bad\uFFFD", t.categories.getValue("CAT00001").name.value)
        assertEquals("Bad\uFFFD", t.items.getValue("APP00001").name.value)
        assertEquals(t, (ListCodec.decode(ListCodec.encode(t)) as Decoded.Ok).state)
    }
}
