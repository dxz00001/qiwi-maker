package app.qiwi.q2.android

import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.data.db.QiwiDatabase
import app.qiwi.q2.android.data.repo.*
import app.qiwi.q2.android.data.secret.SecretStore
import app.qiwi.q2.android.data.settings.SettingsStore
import app.qiwi.q2.android.library.ModelImporter
import app.qiwi.q2.android.printer.*
import app.qiwi.q2.android.ui.prepare.*
import app.qiwi.q2.domain.SafetyGate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

/** Real VM and in-memory repositories, without any printer or network endpoint. */
class PrepareBoxSelectionRegressionTest {
    @Test fun validSlotIsAcceptedInvalidSlotIsRejectedAndBusyOperationsKeepTheirChoice() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = QiwiDatabase.inMemory(context)
        val store = ViewModelStore()
        try {
            val library = LibraryRepository(db)
            val printers = PrinterRepository(db, SecretStore(context))
            val audit = AuditRepository(db)
            val settings = SettingsStore(context)
            settings.current()
            val vm = withContext(Dispatchers.Main) {
                PrepareViewModel("missing-synthetic-model", library, printers, HistoryRepository(db), audit, settings,
                    ModelImporter(context, library), PrinterConnections(printers, audit), EngineRegistry(), System::currentTimeMillis)
                    .also { store.put("fixture", it) }
            }
            withTimeout(20_000) { vm.state.first { it.modelLoaded } }
            @Suppress("UNCHECKED_CAST")
            val mutable = PrepareViewModel::class.java.getDeclaredField("_state").apply { isAccessible = true }
                .get(vm) as MutableStateFlow<PrepareUiState>
            val slot = BoxChoice.Slot("slot1", "Slot 1")
            val box = BoxState(true, 1, listOf(BoxSlot(0, 0, true, "PLA", null, null, "slot1")), enableBox = 0)
            withContext(Dispatchers.Main) {
                mutable.value = PrepareUiState(modelLoaded = true, box = box)
                vm.chooseBox(slot)
                assertEquals(slot, vm.state.value.boxChoice)
                assertNull(vm.state.value.startFlow.error)
                assertEquals(SafetyGate.DEFAULT, vm.state.value.gate)
                vm.chooseBox(BoxChoice.Slot("slot999", "invalid"))
                assertEquals(slot, vm.state.value.boxChoice)
                assertNotNull(vm.state.value.startFlow.error)
                mutable.value = vm.state.value.copy(uploading = true)
                vm.chooseBox(BoxChoice.External)
                assertEquals(slot, vm.state.value.boxChoice)
                mutable.value = vm.state.value.copy(uploading = false, starting = true)
                vm.chooseBox(null)
                assertEquals(slot, vm.state.value.boxChoice)
                mutable.value = vm.state.value.copy(starting = false, box = null, startFlow = StartFlowState())
                vm.chooseBox(BoxChoice.External)
                assertEquals(slot, vm.state.value.boxChoice)
                assertNotNull(vm.state.value.startFlow.error)
            }
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
            db.close()
        }
    }
}
