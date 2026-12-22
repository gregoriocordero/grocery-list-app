package app.grocerylist

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.grocerylist.ui.AppNav
import app.grocerylist.ui.AppTheme
import app.grocerylist.ui.StartGate

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as GroceryApp
        setContent {
            AppTheme {
                StartGate(open = { app.open() }, lists = { app.lists }) { lists -> AppNav(lists, app.settings) }
            }
        }
    }
}
