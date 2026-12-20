package github.xzynine.checkupdata

import github.xzynine.checkupdata.asset.AssetSpec
import github.xzynine.checkupdata.download.DigestVerifier
import github.xzynine.checkupdata.download.DownloadUrl
import github.xzynine.checkupdata.download.SystemDownloader
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DownloadTest {
    private val spec =
        AssetSpec(
            contentTypes = listOf("application/vnd.android.package-archive"),
            nameSuffixes = listOf(".apk"),
            excludedNameTokens = listOf("debug"),
            abis = listOf("arm64-v8a"),
        )

    @Test
    fun resolveDirectWhenProxyBlank() {
        val r = assertIs<DownloadUrl.Result.Ok>(DownloadUrl.resolve("  ", "https://github.com/a.apk"))
        assertEquals("https://github.com/a.apk", r.url)
    }

    @Test
    fun resolveAddsMissingSlashAndIsIdempotent() {
        val first = assertIs<DownloadUrl.Result.Ok>(DownloadUrl.resolve("https://mirror.example", "https://github.com/a.apk"))
        assertEquals("https://mirror.example/https://github.com/a.apk", first.url)
        val again = assertIs<DownloadUrl.Result.Ok>(DownloadUrl.resolve("https://mirror.example/", first.url))
        assertEquals(first.url, again.url)
    }

    @Test
    fun resolveRejectsInvalidProxy() {
        assertIs<DownloadUrl.Result.Invalid>(DownloadUrl.resolve("ftp://mirror.example/", "https://github.com/a.apk"))
        assertIs<DownloadUrl.Result.Invalid>(DownloadUrl.resolve("https:///", "https://github.com/a.apk"))
        assertIs<DownloadUrl.Result.Invalid>(DownloadUrl.resolve("mirror.example/", "https://github.com/a.apk"))
        assertNull(DownloadUrl.validateProxy("https://mirror.example/"))
    }

    @Test
    fun downloaderSelectsBySpecAndNormalizesUrl() =
        runBlocking<Unit> {
            var capturedUrl = ""
            var capturedDigest: String? = null
            val downloader =
                SystemDownloader { _, url, _, digest ->
                    capturedUrl = url
                    capturedDigest = digest
                    7L
                }
            val release =
                release(
                    "v1.0.0",
                    assets =
                        listOf(
                            asset("app-x86_64-release.apk"),
                            asset("app-universal-release.apk", digest = "sha256:abc"),
                        ),
                )
            val result = downloader.downloadRelease(release, "https://mirror.example", assetSpec = spec)
            val success = assertIs<SystemDownloader.DownloadResult.Success>(result)
            assertEquals("app-universal-release.apk", success.fileName)
            assertEquals(7L, success.downloadId)
            assertEquals("sha256:abc", capturedDigest)
            assertEquals("https://mirror.example/https://github.com/o/r/releases/download/v1.0.0/app-universal-release.apk", capturedUrl)
        }

    @Test
    fun downloaderReturnsNoAssetWhenSpecDoesNotMatch() =
        runBlocking<Unit> {
            val downloader = SystemDownloader { _, _, _, _ -> error("must not start") }
            val result = downloader.downloadRelease(release("v1.0.0", assets = listOf(asset("app.dmg"))), assetSpec = spec)
            assertIs<SystemDownloader.DownloadResult.NoAsset>(result)
        }

    @Test
    fun downloaderRejectsInvalidProxyBeforeStarting() =
        runBlocking<Unit> {
            val downloader = SystemDownloader { _, _, _, _ -> error("must not start") }
            val result = downloader.downloadRelease(release("v1.0.0"), "not-a-url", assetSpec = spec)
            assertIs<SystemDownloader.DownloadResult.Error>(result)
        }

    @Test
    fun digestAndSizeVerification() {
        val dir = Files.createTempDirectory("digest-test").toFile()
        dir.deleteOnExit()
        val file = File(dir, "sample.bin")
        file.writeBytes("hello".toByteArray())
        file.deleteOnExit()
        val sha = DigestVerifier.sha256Hex(file)
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", sha)
        assertTrue(DigestVerifier.verifyDigest(file, "sha256:" + sha))
        assertFalse(DigestVerifier.verifyDigest(file, "sha256:" + "0".repeat(64)))
        assertTrue(DigestVerifier.verifyDigest(file, null))
        assertTrue(DigestVerifier.verifySize(file, 5))
        assertFalse(DigestVerifier.verifySize(file, 6))
        assertTrue(DigestVerifier.verifySize(file, 0))
    }
}