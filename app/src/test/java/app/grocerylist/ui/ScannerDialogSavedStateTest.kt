package app.grocerylist.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * the scanner's text field holds what the person types or pastes: an invitation link (Join), the code of a request
 * (Share) or a move code (Move). Codes and links are never in the saved state of a page. The field is rememberSaveable, so the text goes into
 * the state that Android keeps for the activity (rotation, background).
 */
@RunWith(RobolectricTestRunner::class)
class ScannerDialogSavedStateTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun `what is typed into the scanner field is not part of the saved state`() {
        val registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
        val typed = "ZQXJ-KWVB-7777-UUNN"
        rule.setContent { CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { AppTheme { ScannerDialog(onResult = {}, onCancel = {}) } } }
        rule.onNode(hasSetTextAction()).performTextInput(typed)
        rule.waitForIdle()
        val saved = registry.performSave().values.flatten().map { it.toString() }
        assertTrue("the registry saved nothing at all, so this test proves nothing", saved.isNotEmpty())
        assertFalse("the typed text is in the saved state", saved.any { it.contains(typed) })
    }
}
