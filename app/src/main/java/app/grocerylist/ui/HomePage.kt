package app.grocerylist.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.grocerylist.R

@Composable
fun HomePage() {
    Scaffold(containerColor = appColors().background) { innerPadding ->
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
            color = appColors().textPrimary,
            modifier = Modifier.padding(innerPadding).padding(horizontal = 24.dp, vertical = 16.dp),
        )
    }
}
