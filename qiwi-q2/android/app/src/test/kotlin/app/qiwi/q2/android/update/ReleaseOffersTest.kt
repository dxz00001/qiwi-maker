package app.qiwi.q2.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseOffersTest {
    private val repository = "qiwi-fixture/android"
    private val apk = "QIWI-0.3.0-12.apk"
    private val url = "https://github.com/$repository/releases/download/v0.3.0/$apk"
    private val hash = "ab".repeat(32)

    private fun asset(name: String = apk, link: String = url, digest: String = "sha256:$hash",
        size: Long = 9000, state: String = "uploaded") =
        """{"name":"$name","browser_download_url":"$link","digest":"$digest","size":$size,"state":"$state"}"""

    private fun release(assets: String = asset(), draft: Boolean = false, prerelease: Boolean = false) =
        """{"tag_name":"v0.3.0","draft":$draft,"prerelease":$prerelease,"assets":[$assets]}"""

    @Test fun acceptsOneNewStableApkWithGitHubDigest() {
        val raw = release(assets = asset() + "," + asset(name = "source.zip"))
        assertEquals(ReleaseOffer("0.3.0", 12, url, 9000, hash), ReleaseOffers.parse(raw, repository, 11))
    }

    @Test fun doesNotOfferAnEqualOrOlderVersionCode() {
        assertNull(ReleaseOffers.parse(release(), repository, 12))
        assertNull(ReleaseOffers.parse(release(), repository, 13))
    }

    @Test fun refusesDraftsAndPrereleases() {
        assertNull(ReleaseOffers.parse(release(draft = true), repository, 11))
        assertNull(ReleaseOffers.parse(release(prerelease = true), repository, 11))
    }

    @Test fun rejectsWrongRepositoryAndUnexpectedDownloadUrls() {
        for (bad in listOf(url.replace("https:", "http:"), url.replace("github.com", "github.com.example.org"),
            url.replace(repository, "unrelated/repository"), "$url?extra=1", url.replace("v0.3.0", "v0.4.0"))) {
            assertNull(ReleaseOffers.parse(release(assets = asset(link = bad)), repository, 11))
        }
    }

    @Test fun refusesMissingIntegrityEvidenceOversizedFilesAndAmbiguousReleases() {
        for (bad in listOf(asset(digest = ""), asset(digest = "sha256:bad"), asset(size = 0),
            asset(size = ReleaseOffers.MAX_APK_BYTES + 1), asset(state = "new"), asset() + "," + asset())) {
            assertNull(ReleaseOffers.parse(release(assets = bad), repository, 11))
        }
    }
}
