package app.qiwi.q2.android.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import app.qiwi.q2.android.BuildConfig
import app.qiwi.q2.android.catalog.SafeDownloader
import app.qiwi.q2.android.catalog.readResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class UpdateFileProvider : FileProvider()

internal object AppUpdates {
    const val PREFERENCES = "updates"
    val enabled: Boolean
        get() = BuildConfig.BUILD_TYPE == "release" && BuildConfig.UPDATE_REPOSITORY.isNotEmpty()

    private val metadataClient by lazy { client(12) }
    private val downloads by lazy { client(180) }
    private val assetHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private val checkLock = Mutex()
    private val downloadLock = Mutex()
    private var lastAutomaticCheck: Long? = null
    private var lastOffer: ReleaseOffer? = null

    suspend fun findAvailable(manual: Boolean): ReleaseOffer? = checkLock.withLock {
        check(enabled) { "Update channel is disabled" }
        val now = SystemClock.elapsedRealtime()
        if (!manual && lastAutomaticCheck?.let { now - it < TimeUnit.HOURS.toMillis(6) } == true)
            return@withLock lastOffer
        val repository = BuildConfig.UPDATE_REPOSITORY
        val request = Request.Builder().url("https://api.github.com/repos/$repository/releases/latest")
            .header("Accept", "application/vnd.github+json").build()
        val offer = withContext(Dispatchers.IO) {
            metadataClient.newCall(request).readResponse { response ->
                if (!response.isSuccessful) throw IOException("Release service returned HTTP ${response.code}")
                val source = response.body?.source() ?: throw IOException("Missing release metadata")
                if (source.request(ReleaseOffers.MAX_METADATA_BYTES + 1L)) throw IOException("Release metadata too large")
                ReleaseOffers.parse(source.readUtf8(), repository, BuildConfig.VERSION_CODE.toLong())
            }
        }
        lastOffer = offer
        lastAutomaticCheck = now
        offer
    }

    fun markNoticeOnce(context: Context, offer: ReleaseOffer): Boolean {
        val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (prefs.getLong("noticed_version", 0L) >= offer.code) return false
        prefs.edit { putLong("noticed_version", offer.code) }
        return true
    }

    suspend fun fetch(context: Context, offer: ReleaseOffer): File = downloadLock.withLock {
        check(enabled) { "Update channel is disabled" }
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "app-updates")
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create update directory")
            val ready = File(dir, "${offer.code}.apk")
            if (ready.isFile && ready.length() == offer.size &&
                ready.inputStream().use { input -> hash(input) } == offer.sha256 && matchesInstalledApp(context, ready, offer)) {
                return@withContext ready
            }
            dir.listFiles()?.filter { it.isFile && it.name.matches(Regex("[0-9]+(?:\\.part)?\\.apk")) }?.forEach { it.delete() }
            val part = File(dir, "${offer.code}.part.apk")
            try {
                readAsset(offer.url.toHttpUrl()) { response ->
                    val body = response.body
                    if (!response.isSuccessful || body == null) throw IOException("Update download failed")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var received = 0L
                    part.outputStream().use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n == -1) break
                                received += n
                                if (received > offer.size) throw IOException("Unexpected update size")
                                digest.update(buffer, 0, n)
                                output.write(buffer, 0, n)
                            }
                        }
                    }
                    if (received != offer.size || hex(digest.digest()) != offer.sha256)
                        throw IOException("Update checksum mismatch")
                }
                if (!matchesInstalledApp(context, part, offer)) throw IOException("Update package or signer mismatch")
                if (!part.renameTo(ready)) throw IOException("Cannot stage update")
                ready
            } finally {
                part.delete()
            }
        }
    }

    fun openInstaller(context: Context, file: File) {
        check(enabled) { "Update channel is disabled" }
        val intent = if (!context.packageManager.canRequestPackageInstalls()) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
        } else {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun client(seconds: Long): OkHttpClient = SafeDownloader.defaultClient().newBuilder()
        .callTimeout(seconds, TimeUnit.SECONDS).build()

    private suspend fun readAsset(start: HttpUrl, consume: (Response) -> Unit) {
        var url = start
        repeat(4) {
            if (!url.isHttps || url.port != 443 || url.host !in assetHosts ||
                url.username.isNotEmpty() || url.password.isNotEmpty()) throw IOException("Unexpected update destination")
            val redirect = downloads.newCall(Request.Builder().url(url).build()).readResponse { response ->
                if (response.isRedirect) {
                    response.header("Location")?.let(url::resolve) ?: throw IOException("Missing update destination")
                } else {
                    consume(response)
                    null
                }
            }
            url = redirect ?: return
        }
        throw IOException("Too many update redirects")
    }

    @Suppress("DEPRECATION") // Supported Android 8 devices use GET_SIGNATURES.
    private fun matchesInstalledApp(context: Context, file: File, offer: ReleaseOffer): Boolean {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: return false
        val current = pm.getPackageInfo(context.packageName, flags)
        fun signers(info: PackageInfo): Set<String> {
            val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
            return signatures.orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
        }
        val currentSigners = signers(current)
        return archive.packageName == current.packageName &&
            archive.versionName == offer.version &&
            PackageInfoCompat.getLongVersionCode(archive) == offer.code &&
            offer.code > PackageInfoCompat.getLongVersionCode(current) &&
            currentSigners.isNotEmpty() && currentSigners == signers(archive)
    }

    private fun hash(input: java.io.InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n == -1) return hex(digest.digest())
            digest.update(buffer, 0, n)
        }
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
