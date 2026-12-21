package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.grocerylist.GroceryApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Used when the application is not a [GroceryApp] (tests). Lives as long as the process. */
private val processWrites = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/**
 * The scope that saves run in. A page's own scope ends when the page leaves the screen, which cancels a save that
 * is still waiting; this one does not, so every tap made before Back is saved.
 */
@Composable
fun rememberWrites(): CoroutineScope {
    val app: Context = LocalContext.current.applicationContext
    return remember(app) { (app as? GroceryApp)?.writes ?: processWrites }
}
