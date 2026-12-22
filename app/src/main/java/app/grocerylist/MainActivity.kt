package app.grocerylist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import app.grocerylist.data.OpenResult
import kotlinx.coroutines.launch
import app.grocerylist.ui.AppNav
import app.grocerylist.ui.AppTheme
import app.grocerylist.ui.JoinRuns
import app.grocerylist.ui.StartGate

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(Language.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as GroceryApp
        // A restored activity (a recreate, or the app back after Android ended its process) gets the task's first intent again, with the link in it:
        // That link was taken already, so it is only cleared. Limit: the copy Android keeps for the task itself cannot be changed by the app; a
        // fresh launch from Recents after the activity was finished can bring the link once more, and the second take of the same link finds its pending join.
        if (savedInstanceState == null) {
            app.forgetMovePages()
            takeInvitation(intent)
        } else intent.data = null
        setContent {
            AppTheme {
                // Nothing of the sharing code is touched before the database is open: the objects are built inside the gate.
                StartGate(open = { app.open().also { if (it is OpenResult.Opened) deliverLink(app) } }, lists = { app.lists }) { lists ->
                    AppNav(lists, app.settings, app.joinRuns, app.moveTools, app.shareTools)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeInvitation(intent)
    }

    /** Moves the invitation of a link into memory and clears it from the intent: the secret part must not stay there. */
    private fun takeInvitation(i: Intent) {
        val text = JoinRuns.textFrom(i.dataString)
        i.data = null
        if (text == null) return
        // The link waits in the app until the database is open: the join objects are not built before (the gate).
        val app = application as GroceryApp
        app.waitForLink(text)
        // The gate also delivers it, after every open it makes (a "Try again" that works): the first open here may have failed.
        lifecycleScope.launch { if (app.open() is OpenResult.Opened) deliverLink(app) }
    }

    /** Main thread only. The link is handed over once. */
    private fun deliverLink(app: GroceryApp) {
        app.takeWaitingLink()?.let { app.joinRuns.arrive(it) }
    }
}
