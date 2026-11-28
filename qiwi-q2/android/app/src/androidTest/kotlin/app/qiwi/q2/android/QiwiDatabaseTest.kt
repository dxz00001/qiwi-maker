package app.qiwi.q2.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.data.db.AuditEventEntity
import app.qiwi.q2.android.data.db.CollectionEntity
import app.qiwi.q2.android.data.db.CollectionModelCrossRef
import app.qiwi.q2.android.data.db.FavoriteEntity
import app.qiwi.q2.android.data.db.ModelEntity
import app.qiwi.q2.android.data.db.PrintHistoryEntity
import app.qiwi.q2.android.data.db.PrinterEntity
import app.qiwi.q2.android.data.db.QiwiDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QiwiDatabaseTest {
    private lateinit var db: QiwiDatabase

    @Before
    fun setUp() {
        db = QiwiDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun model(id: String, sha: String?, demo: Boolean = false) = ModelEntity(
        id = id, title = "Modelo $id", sourceType = "LOCAL", canonicalUrl = null, externalId = null, profileId = null,
        author = null, license = null, format = "STL", localPath = null, sha256 = sha, sizeBytes = 100,
        inspectionJson = null, isDemo = demo, notes = "", createdAt = id.length.toLong(), lastAccessedAt = 1,
    )

    @Test
    fun modelsFavoritesAndCollections() = runBlocking<Unit> {
        val models = db.modelDao()
        models.insert(model("a", "sha-a"))
        models.insert(model("b", "sha-b"))
        assertEquals(2, models.observeAll().first().size)
        assertEquals("a", models.findBySha256("sha-a")?.id)
        assertNull(models.findBySha256("nada"))

        db.favoriteDao().insert(FavoriteEntity("a", 1))
        assertTrue(db.favoriteDao().observeIsFavorite("a").first())
        assertFalse(db.favoriteDao().observeIsFavorite("b").first())

        val cols = db.collectionDao()
        cols.insert(CollectionEntity("c1", "Projetos", 1))
        cols.addModel(CollectionModelCrossRef("c1", "a", 1))
        cols.addModel(CollectionModelCrossRef("c1", "a", 2)) // ignorado
        val withCount = cols.observeWithCounts().first()
        assertEquals(1, withCount.single().modelCount)
        assertEquals(listOf("a"), cols.observeModels("c1").first().map { it.id })
        cols.rename("c1", "Oficina")
        assertEquals("Oficina", cols.observeById("c1").first()?.name)

        models.updateNotes("b", "nota")
        assertEquals("nota", models.getById("b")?.notes)
    }

    @Test
    fun legacyDemoCleanupRemovesOnlyDemoRows() = runBlocking<Unit> {
        // Versões antigas semeavam modelos [Demo]; a inicialização agora apaga só eles (uma vez).
        val models = db.modelDao()
        models.insert(model("demo-0001", null, demo = true))
        models.insert(model("demo-0002", null, demo = true))
        models.insert(model("real", "sha"))
        assertEquals(2, models.countDemo())
        assertEquals(listOf("demo-0001", "demo-0002"), models.demoIds().sorted())
        assertEquals(2, models.deleteDemo())
        assertEquals(0, models.countDemo())
        assertEquals(listOf("real"), models.getAll().map { it.id })
    }

    @Test
    fun spoolsCrudAndDeduct() = runBlocking<Unit> {
        val dao = db.spoolDao()
        dao.upsert(app.qiwi.q2.android.data.db.SpoolEntity("s1", "PLA", "QIDI", "#8BD320", 1000.0, 1000.0, 120.0, null, "", 1, 1))
        dao.setRemaining("s1", 875.5, 2)
        assertEquals(875.5, dao.getById("s1")!!.remainingGrams, 0.0)
        assertEquals(1, dao.observeAll().first().size)
        dao.delete("s1")
        assertNull(dao.getById("s1"))
    }

    @Test
    fun printersHistoryAndAudit() = runBlocking<Unit> {
        val printers = db.printerDao()
        printers.upsert(
            PrinterEntity("p", "Q2", "192.168.0.50", 7125, null, null, null, null, hasApiKey = true, isSimulated = false, createdAt = 1),
        )
        printers.updateLastSeen("p", 500)
        assertEquals(500L, printers.getById("p")?.lastSeenAt)

        db.historyDao().insert(
            PrintHistoryEntity("h", "p", null, "peca.gcode", "abc", "UPLOADED", null, null, null, "motor=QIDIStudio", "", 3),
        )
        assertEquals("UPLOADED", db.historyDao().observeForPrinter("p").first().single().state)

        val id = db.auditDao().insert(AuditEventEntity(timestamp = 1, action = "UPLOAD", printerId = "p", result = "OK", detail = "x"))
        assertTrue(id > 0)
        assertNotNull(db.auditDao().observeRecent(10).first().firstOrNull())
    }
}
