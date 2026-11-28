package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.BrowserCookieAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors

class BrowserCookieAccessTest {
    @Test fun aColdPublicRequestDoesNotReadOrDispatchToTheBrowserProvider() = runBlocking<Unit> {
        val access = BrowserCookieAccess(Dispatchers.Main) {
            fail("A cold public request must not initialize CookieManager/Chromium")
            null
        }
        // No Android Main dispatcher is installed in this JVM test: using it would also fail.
        assertNull(access.forRequest("https://makerworld.com/en/models/42"))
    }

    @Test fun initializedCookiesAreReadOnTheMainOwnerAndLogoutChangesAreNotCached() = runBlocking<Unit> {
        var ownerThread: Thread? = null
        Executors.newSingleThreadExecutor { task -> Thread(task, "cookie-main-owner").also { ownerThread = it } }
            .asCoroutineDispatcher().use { main ->
                var cookie: String? = "session=first"
                var readerThread: Thread? = null
                val access = BrowserCookieAccess(main) {
                    readerThread = Thread.currentThread()
                    cookie
                }
                access.onProviderInitialized()
                assertEquals("session=first", withContext(Dispatchers.Default) { access.forRequest("https://makerworld.com") })
                assertSame(ownerThread, readerThread)
                cookie = null
                assertNull(access.forRequest("https://makerworld.com"))
                cookie = "session=second"
                assertEquals("session=second", access.forRequest("https://makerworld.com"))
            }
    }
}
