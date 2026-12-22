package app.grocerylist.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Made the frozen files of format 1, once, with the code of the first release: FREEZE_SAMPLES_DIR=<folder> ./gradlew
 * testDebugUnitTest --tests '*FrozenSamplesMaker'. Without that variable it does nothing. The files go to
 * app/src/test/resources/frozen/. Do not run it again for a later format: those files stay as they are.
 */
@RunWith(RobolectricTestRunner::class)
class FrozenSamplesMaker {
    @Test
    fun makeTheFiles() = runBlocking<Unit> {
        val target = System.getenv("FREEZE_SAMPLES_DIR")
        assumeNotNull(target)
        val dir = File(target!!).apply { mkdirs() }
        val keys = KeyFile.inDirectory(dir)
        keys.update { FrozenSample.keyData() }

        val context: Context = ApplicationProvider.getApplicationContext()
        val name = "made.db"
        context.getDatabasePath(name).delete()
        val db = openAppDatabase(context, name)
        val store = ListStore(db)
        for (one in FrozenSample.lists()) store.createList(one.state, one.local)
        for (one in FrozenSample.lists()) assertEquals(one.state, store.read(one.state.id))
        db.close()
        val file = context.getDatabasePath(name)
        assertEquals(false, File(file.path + "-wal").exists())
        file.copyTo(File(dir, "lists-v1.db"), overwrite = true)
        File(dir, KeyFile.FILE_NAME).renameTo(File(dir, "keys-v1.json"))
    }
}
