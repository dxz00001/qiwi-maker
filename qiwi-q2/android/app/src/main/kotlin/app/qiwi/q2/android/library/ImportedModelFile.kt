package app.qiwi.q2.android.library

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Keep the previous model usable until the database points at a complete new copy. */
internal suspend fun <T> publishImportedModelFile(
    staged: File,
    directory: File,
    extension: String,
    previous: File?,
    persist: suspend (File) -> T,
): T {
    val destination = File(directory, "${UUID.randomUUID()}.$extension")
    var published = false
    try {
        currentCoroutineContext().ensureActive()
        if (!staged.renameTo(destination)) {
            staged.copyTo(destination, overwrite = false)
            staged.delete()
        }
        currentCoroutineContext().ensureActive()
        // Cancellation must not remove a file whose database transaction has just committed.
        return withContext(NonCancellable) {
            val result = persist(destination)
            published = true
            runCatching {
                previous?.canonicalFile?.takeIf {
                    it.parentFile == directory.canonicalFile && it != destination.canonicalFile
                }?.delete()
            }
            result
        }
    } finally {
        if (!published) destination.delete()
    }
}
