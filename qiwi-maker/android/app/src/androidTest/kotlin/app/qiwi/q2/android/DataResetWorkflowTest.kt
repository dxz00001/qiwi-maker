package app.qiwi.q2.android

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.android.library.UserWorkRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Opt-in destructive workflow on an explicitly disposable, initially empty debug installation. */
@RunWith(AndroidJUnit4::class)
class DataResetWorkflowTest {
    @Test fun resetDrainsRetainedOwnersAndImportsBeforeRemovingData() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableDataReset") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = (context.applicationContext as QiwiApp).container
        assumeTrue("Only a disposable empty installation may run this workflow",
            container.library.getAllEntities().isEmpty() && container.printers.getAll().isEmpty() && container.spools.getAll().isEmpty())
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        val owner = SupervisorJob()
        val scope = CoroutineScope(owner + Dispatchers.Default)
        val began = CompletableDeferred<Unit>()
        val cancelling = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val directory = File(context.filesDir, "models").apply { mkdirs() }
        val marker = File(directory, "wipe-synthetic-marker.stl").apply { writeText("synthetic") }
        fun model(id: String) = ModelEntity(id,"Synthetic wipe fixture","LOCAL",null,null,null,null,null,
            "STL",marker.absolutePath,null,marker.length(),null,false,"Synthetic fixture",1,1)
        try {
            container.library.insert(model("wipe-before"))
            withContext(Dispatchers.IO) { container.secrets.putApiKey("wipe-only", "synthetic-not-real") }
            UserWorkRegistry.register(owner)
            scope.launch {
                try { began.complete(Unit); awaitCancellation() }
                finally { withContext(NonCancellable + Dispatchers.IO) {
                    cancelling.complete(Unit)
                    release.await()
                    marker.writeText("late synthetic commit")
                    container.library.insert(model("wipe-late"))
                } }
            }
            began.await()
            val version = container.resetVersion.value
            val wiping = async { container.wipeAllData() }
            withTimeout(20_000) { cancelling.await() }
            assertFalse(wiping.isCompleted)
            // A share arriving during reset must be drained/rejected, never resurrected afterwards.
            container.intake.handleText("https://makerworld.com/en/models/123-wipe-fixture")
            release.complete(Unit)
            withTimeout(30_000) { wiping.await() }
            assertTrue(container.library.getAllEntities().isEmpty())
            assertTrue(container.printers.getAll().isEmpty())
            assertFalse(marker.exists())
            assertFalse(withContext(Dispatchers.IO) { container.secrets.hasApiKey("wipe-only") })
            assertNull(container.intake.quickPrint.value)
            assertTrue(container.intake.notices.value.isEmpty())
            assertEquals(version + 1, container.resetVersion.value)
            assertNull(container.resetError)
            // Wait for the fresh task created by the real MainActivity reset observer.
            withTimeout(10_000) { container.settings.settings.first() }
        } finally {
            release.complete(Unit)
            owner.cancelAndJoin()
            scenario.close()
        }
    }
}
