package app.qiwi.q2.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.data.db.QiwiDatabase
import app.qiwi.q2.android.data.db.SpoolEntity
import app.qiwi.q2.android.data.repo.LibraryRepository
import app.qiwi.q2.android.data.repo.SaveLinkResult
import app.qiwi.q2.android.data.repo.SpoolRepository
import app.qiwi.q2.model.CatalogLink
import app.qiwi.q2.model.ModelSourceType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryConcurrencyTest {
    private lateinit var db: QiwiDatabase

    @Before fun open() {
        db = QiwiDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After fun close() { db.close() }

    @Test fun simultaneousSaveOfOneLinkCreatesOnlyOneModel() = runBlocking<Unit> {
        val link = CatalogLink(ModelSourceType.MAKERWORLD, "https://makerworld.com/en/models/123", "123", null, null)
        val start = CompletableDeferred<Unit>()
        val calls = List(24) {
            async(Dispatchers.IO) {
                start.await()
                // Independent repositories must still coordinate through the same Room transaction.
                LibraryRepository(db).saveLink(link, "Concurrency fixture")
            }
        }
        start.complete(Unit)
        val saved = calls.awaitAll()
        assertEquals(1, saved.count { it is SaveLinkResult.Created })
        assertEquals(1, saved.map { it.modelId }.toSet().size)
        assertEquals(1, db.modelDao().getAll().size)
    }

    @Test fun simultaneousConsumptionDoesNotLoseAnyDeduction() = runBlocking<Unit> {
        db.spoolDao().upsert(SpoolEntity("spool", "PLA", "", "#FFFFFF", 1000.0, 1000.0, null, null, "", 1, 1))
        val start = CompletableDeferred<Unit>()
        val calls = List(16) {
            async(Dispatchers.IO) {
                start.await()
                SpoolRepository(db).deduct("spool", 25.0)
            }
        }
        start.complete(Unit)
        calls.awaitAll()
        assertEquals(600.0, db.spoolDao().getById("spool")!!.remainingGrams, 0.0)
    }
}
