package app.qiwi.q2.android

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.android.data.db.QiwiDatabase
import app.qiwi.q2.android.data.repo.AuditRepository
import app.qiwi.q2.android.data.repo.HistoryRepository
import app.qiwi.q2.android.data.repo.LibraryRepository
import app.qiwi.q2.android.data.repo.PrinterRepository
import app.qiwi.q2.android.data.secret.SecretStore
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.library.ModelImporter
import app.qiwi.q2.android.printer.EngineRegistry
import app.qiwi.q2.android.printer.LocalEngineHook
import app.qiwi.q2.android.printer.PrinterConnections
import app.qiwi.q2.android.ui.prepare.PrepareViewModel
import app.qiwi.q2.android.ui.prepare.SlicingState
import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.domain.slicing.SliceCapabilities
import app.qiwi.q2.domain.slicing.SliceEngine
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.domain.slicing.SliceProgress
import app.qiwi.q2.domain.slicing.SliceRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Exercises the actual ViewModel with a fake slicer and an empty in-memory printer DB. No hardware. */
@RunWith(AndroidJUnit4::class)
class PrepareCancellationTest {
    @Test fun oldCancellationCannotReplaceTheNewPreparationState() = runBlocking<Unit> {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = QiwiDatabase.inMemory(ctx)
        val settings = SettingsStore(ctx)
        val previous = settings.current()
        val oldProvider = LocalEngineHook.provider
        val store = ViewModelStore()
        val dir = File(ctx.cacheDir, "prepare-cancel-${System.nanoTime()}").apply { mkdirs() }
        val input = File(dir, "fixture.stl").apply { writeBytes(ByteArray(84)) }
        val firstStarted = CompletableDeferred<Unit>()
        val oldCancelling = CompletableDeferred<Unit>()
        val releaseOld = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val fake = object : SliceEngine {
            override val engineId = "test-prepare-cancellation"
            private var calls = 0
            override suspend fun capabilities() = SliceCapabilities(
                engineId, "fixture", EngineLocation.PHONE, setOf(SliceFeature.STL), setOf("qidi-q2"), true,
            )
            override fun slice(request: SliceRequest) = flow {
                calls++
                if (calls == 1) {
                    firstStarted.complete(Unit)
                    try { awaitCancellation() } finally {
                        withContext(NonCancellable) {
                            oldCancelling.complete(Unit)
                            releaseOld.await()
                        }
                    }
                } else {
                    emit(SliceProgress.Running(42, "new-request"))
                    secondStarted.complete(Unit)
                    awaitCancellation()
                }
            }
            override suspend fun cancel(jobId: String) = Unit
        }
        try {
            LocalEngineHook.provider = { fake }
            val library = LibraryRepository(db)
            library.insert(ModelEntity(
                id = "cancellation-fixture", title = "Fixture", sourceType = "LOCAL", canonicalUrl = null,
                externalId = null, profileId = null, author = null, license = null, format = "STL",
                localPath = input.absolutePath, sha256 = "fixture", sizeBytes = input.length(), inspectionJson = null,
                isDemo = false, notes = "", createdAt = 1, lastAccessedAt = 1,
            ))
            val printerRepo = PrinterRepository(db, SecretStore(ctx))
            val audit = AuditRepository(db)
            val vm = withContext(Dispatchers.Main) {
                PrepareViewModel(
                    "cancellation-fixture", library, printerRepo, HistoryRepository(db), audit, settings,
                    ModelImporter(ctx, library), PrinterConnections(printerRepo, audit), EngineRegistry(), System::currentTimeMillis,
                ).also { store.put("fixture", it) }
            }
            withTimeout(20_000) { vm.state.first { it.canSlice } }
            withContext(Dispatchers.Main) { vm.slice() }
            withTimeout(10_000) { firstStarted.await() }
            withContext(Dispatchers.Main) { vm.cancelSlice(); vm.slice() }
            withTimeout(10_000) { oldCancelling.await(); secondStarted.await() }
            releaseOld.complete(Unit)
            // Let the old coroutine leave its non-cancellable engine cleanup and run its catch.
            withContext(Dispatchers.Main) { repeat(4) { yield() } }
            assertEquals(SlicingState.Running(42, "new-request"), vm.state.value.slicing)
        } finally {
            releaseOld.complete(Unit)
            withContext(Dispatchers.Main) { store.clear() }
            LocalEngineHook.provider = oldProvider
            settings.setLastSliceChoices(previous.lastFilamentPreset, previous.lastQualityKey, previous.lastSpoolId)
            db.close()
            dir.deleteRecursively()
        }
    }
}
