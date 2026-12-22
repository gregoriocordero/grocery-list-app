package app.grocerylist.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.data.Lists
import app.grocerylist.data.OpenResult
import app.grocerylist.ui.components.PillButton

/**
 * The start of the app. While the lists open nothing is shown; when they cannot be opened, a page says why. It never
 * deletes or creates anything, so the app cannot loop through crashes and the lists are still there afterwards.
 */
@Composable
fun StartGate(open: suspend () -> OpenResult, lists: () -> Lists, content: @Composable (Lists) -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    val result by produceState<OpenResult?>(null, attempt) {
        value = null
        value = open()
    }
    when (result) {
        null -> Unit
        is OpenResult.Opened -> content(lists())
        OpenResult.CannotOpen -> StartProblem(R.string.start_cannot_open, tryAgain = { attempt++ })
        OpenResult.Newer -> StartProblem(R.string.start_newer)
        OpenResult.Damaged -> StartProblem(R.string.start_damaged)
    }
}

@Composable
private fun StartProblem(@StringRes text: Int, tryAgain: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp, androidx.compose.ui.Alignment.CenterVertically),
    ) {
        Text(
            stringResource(R.string.start_problem_title),
            style = MaterialTheme.typography.headlineSmall,
            color = appColors().textPrimary,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, color = appColors().textPrimary)
        if (tryAgain != null) PillButton(stringResource(R.string.start_try_again), onClick = tryAgain, modifier = Modifier.fillMaxWidth())
    }
}
