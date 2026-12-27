package app.grocerylist.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class QrCodeLandscapeTest {
    @get:Rule val rule = createComposeRule()

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun `in landscape the code fits on the screen`() {
        rule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) { QrCode("invented", "code", Modifier.fillMaxWidth()) }
        }
        val b = rule.onNodeWithContentDescription("code").getUnclippedBoundsInRoot()
        assertTrue("height ${b.height}", b.height <= 320.dp && b.height >= 240.dp)
        assertEquals(b.width.value, b.height.value, 1f)
    }
}
