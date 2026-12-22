package app.grocerylist.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.grocerylist.GroceryApp
import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.MoveSlot
import java.util.concurrent.TimeUnit

/**
 * A list is shared when its state has at least one relay. Keys do not decide it: every list has keys
 * from the moment it is made. The move, the sync rounds and the scheduler all use this one definition.
 */
suspend fun isShared(store: ListStore, listId: String): Boolean = store.read(listId)?.relays?.isNotEmpty() == true

/**
 * The lists this phone shares: a local record in normal state, a key file entry and at least one relay ([isShared]), and the
 * lists of an open move confirmation, whose rows may not be stored yet (so that the schedule stays on until [MoveIn.resume] is done).
 */
suspend fun sharedLists(store: ListStore, keys: KeyFile, ownRelays: List<String> = emptyList()): List<SharedList> {
    val kd = (keys.load() as? KeyFile.Load.Ok)?.data ?: return emptyList()
    val moving = (kd.move as? MoveSlot.Ack)?.lists?.keys.orEmpty()
    return kd.lists.keys.mapNotNull { id ->
        if (id in moving) SharedList(id, ownRelays)
        else store.local(id)?.takeIf { it.state == LocalState.NORMAL && isShared(store, id) }?.let { SharedList(id, ownRelays) }
    }
}

/** Every 15 minutes while a list is shared. Rounds use the app's one [Sync] and the phone's Settings relays. */
object SyncWork {
    const val NAME = "grocery-sync"

    fun setSharing(context: Context, shared: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!shared) {
            wm.cancelUniqueWork(NAME)
            return
        }
        wm.enqueueUniquePeriodicWork(
            NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as GroceryApp).syncShared()
        return Result.success()
    }
}
