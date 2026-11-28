package app.qiwi.q2.android

import app.qiwi.q2.android.library.publishImportedModelFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ImportedModelFileTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun failedDatabaseWritePreservesThePreviousModelAndRemovesTheNewCopy() = runTest {
        val directory = temporary.newFolder()
        val old = File(directory, "existing.stl").apply { writeText("previous mesh") }
        val staged = File(directory, "new.part").apply { writeText("replacement mesh") }
        try {
            publishImportedModelFile(staged, directory, "stl", old) { complete ->
                assertEquals("replacement mesh", complete.readText())
                assertEquals("previous mesh", old.readText())
                throw IOException("database write failed")
            }
            fail("Expected database failure")
        } catch (_: IOException) {
            assertEquals("previous mesh", old.readText())
            assertEquals(listOf(old), directory.listFiles()!!.toList())
        }
    }

    @Test fun previousFileIsRemovedOnlyAfterTheNewPathIsPersisted() = runTest {
        val directory = temporary.newFolder()
        val old = File(directory, "existing.stl").apply { writeText("old") }
        val staged = File(directory, "new.part").apply { writeText("new") }
        val persisted = publishImportedModelFile(staged, directory, "stl", old) { complete ->
            assertTrue(old.exists())
            complete
        }
        assertEquals("new", persisted.readText())
        assertFalse(old.exists())
        assertEquals(listOf(persisted), directory.listFiles()!!.toList())
    }

    @Test fun cancellingDuringDatabaseCommitKeepsThePublishedFile() = runTest {
        val directory = temporary.newFolder()
        val old = File(directory, "existing.stl").apply { writeText("old") }
        val staged = File(directory, "new.part").apply { writeText("new") }
        val committing = CompletableDeferred<Unit>()
        var persisted: File? = null
        val job = launch {
            publishImportedModelFile(staged, directory, "stl", old) { complete ->
                committing.complete(Unit)
                delay(100)
                persisted = complete
            }
        }
        committing.await()
        job.cancel()
        job.join()
        assertEquals("new", persisted!!.readText())
        assertFalse(old.exists())
    }

    @Test fun replacingAModelNeverDeletesAnUnrelatedFileOutsideTheModelsDirectory() = runTest {
        val directory = temporary.newFolder()
        val unrelated = temporary.newFile().apply { writeText("keep") }
        val staged = File(directory, "new.part").apply { writeText("new") }
        publishImportedModelFile(staged, directory, "stl", unrelated) { }
        assertEquals("keep", unrelated.readText())
    }
}
