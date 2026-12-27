package app.grocerylist.ui

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NavStateTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the same page opened twice gets two keys`() {
        val nav = Navigator(mutableStateListOf(Entry("root", Page.Lists)))
        nav.open(Page.List("ABCDEFGHIJKLMNOPQRSTUV"))
        val first = nav.currentEntry.key
        nav.open(Page.List("ABCDEFGHIJKLMNOPQRSTUV"))
        assertNotEquals(first, nav.currentEntry.key)
        assertNotEquals("root", nav.currentEntry.key)
        val removed = nav.back()
        assertEquals(nav.currentEntry.key, first)
        assertNotEquals(removed!!.key, first)
    }

    @Test
    fun `the first page never leaves the stack`() {
        val nav = Navigator(mutableStateListOf(Entry("only", Page.Lists)))
        assertEquals(null, nav.back())
        assertTrue(nav.current == Page.Lists)
    }

    /** A page below keeps its typed text; a new entry starts empty; a dropped entry forgets its text. */
    @Test
    fun `each entry keeps its own state and a dropped one forgets it`() {
        var top by mutableStateOf("first")
        var holderRef: SaveableStateHolder? = null
        rule.setContent {
            val holder = rememberSaveableStateHolder()
            holderRef = holder
            holder.SaveableStateProvider(top) { Probe() }
        }
        rule.onNodeWithTag("field").performTextReplacement("kept")
        rule.runOnIdle { top = "second" }
        rule.onNodeWithTag("field").assertTextEquals("")
        rule.runOnIdle { top = "first" }
        rule.onNodeWithTag("field").assertTextEquals("kept")
        rule.runOnIdle { top = "second" }
        rule.runOnIdle { holderRef!!.removeState("first") }
        rule.runOnIdle { top = "first" }
        rule.onNodeWithTag("field").assertTextEquals("")
    }
}

@Composable
private fun Probe() {
    var text by rememberSaveable { mutableStateOf("") }
    BasicTextField(value = text, onValueChange = { text = it }, modifier = Modifier.testTag("field"))
}
