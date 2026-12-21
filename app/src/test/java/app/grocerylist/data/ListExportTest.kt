package app.grocerylist.data

import app.grocerylist.shared.Outcome
import app.grocerylist.shared.deleteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Random

/** Pure JVM. Invented names only. */
class ListExportTest {
    private val me = "a".repeat(64)
    private val date = LocalDate.of(2026, 12, 21)

    @Test
    fun aStateRestoredFromAFileExportsTheSameFile() {
        val data = ListData(
            "Weekend \"quoted\"",
            listOf(
                CategoryData("Dairy", listOf(ItemData("Oat milk", "1 l", true, 2, 0), ItemData("Cheese", null, false, null, -3))),
                CategoryData("Empty", emptyList()),
                CategoryData("Fruit", listOf(ItemData("Pear \uD83C\uDF50", null, true, null, 7))),
            ),
        )
        assertEquals(data, importedState("ID000001", me, data, Random(1)).toListData())
    }

    @Test
    fun deletedItemsAreNotExported() {
        val data = ListData("Trip", listOf(CategoryData("Shelf", listOf(ItemData("Tea", null, true, null, 0), ItemData("Jam", null, true, null, 0)))))
        val state = importedState("ID000002", me, data, Random(2))
        val tea = state.items.entries.single { it.value.name.value == "Tea" }.key
        val after = (deleteItem(state, me, tea) as Outcome.Done).state
        assertEquals(listOf("Jam"), after.toListData().categories.single().items.map { it.name })
    }

    @Test
    fun fileNamesDropCharactersAFileSystemRefuses() {
        assertEquals("a-b-c------d-2026-12-21.json", exportFileName("a/b:c*?\"<>|d", date))
        assertEquals("list-2026-12-21.json", exportFileName("   ", date))
        assertEquals("tab-or-line-2026-12-21.json", exportFileName("tab\tor\nline", date))
        assertFalse(exportFileName("..hidden", date).startsWith("."))
    }

    @Test
    fun longNamesAreCutByCodePoints() {
        val name = "\uD83C\uDF50".repeat(70)
        val file = exportFileName(name, date)
        val stem = file.removeSuffix("-2026-12-21.json")
        assertEquals(60, stem.codePointCount(0, stem.length))
        assertEquals(stem.length, String(stem.toByteArray(Charsets.UTF_8), Charsets.UTF_8).length)
    }

    @Test
    fun aFileIsSharedOnlyWhenItReadsBackAsWritten() {
        val file = ListFile.One(ListData("Trip", listOf(CategoryData("Shelf", listOf(ItemData("Tea", null, true, null, 5))))))
        val bytes = ListFile.encode(file).toByteArray(Charsets.UTF_8)
        assertTrue(ListFile.readsBack(file, bytes))
        assertFalse(ListFile.readsBack(file, bytes.copyOf().also { it[it.indexOf('5'.code.toByte())] = '6'.code.toByte() }))
        assertFalse(ListFile.readsBack(file, bytes.copyOf(bytes.size - 1)))
        assertFalse(ListFile.readsBack(file, ListFile.encode(ListFile.Template(listOf("Tea"))).toByteArray(Charsets.UTF_8)))
    }
}
