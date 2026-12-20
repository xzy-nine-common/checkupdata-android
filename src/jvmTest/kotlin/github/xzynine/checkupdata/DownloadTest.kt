package github.xzynine.checkupdata

import github.xzynine.checkupdata.asset.AssetSpec
import github.xzynine.checkupdata.download.DigestVerifier
import github.xzynine.checkupdata.download.DownloadSource
import github.xzynine.checkupdata.download.DownloadSourceConfig
import github.xzynine.checkupdata.download.DownloadSourceMode
import github.xzynine.checkupdata.download.DownloadUrl
import github.xzynine.checkupdata.download.SourceProbeEvaluator
import github.xzynine.checkupdata.download.SystemDownloader
import github.xzynine.checkupdata.internal.DownloadProbe
import github.xzynine.checkupdata.internal.DownloadStartException
import github.xzynine.checkupdata.internal.DownloadStarter
import github.xzynine.checkupdata.internal.ProbeResponse
import github.xzynine.checkupdata.internal.StartedDownload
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

    private val zipProbe = DownloadProbe { _, _, _, _ ->
        ProbeResponse(206, 2, declaredTotalSize = 100L, firstBytes = byteArrayOf(0x50, 0x4B))
    }

    private val unusedStarter = DownloadStarter { _, _, _, _, _ -> error("must not start") }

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
    fun autoPrefersAvailableMirrorInConfiguredOrder() =
        runBlocking<Unit> {
            val probed = mutableListOf<String>()
            val probe =
                DownloadProbe { url, _, _, _ ->
                    probed += url
                    if (url.startsWith("https://github.com/")) {
                        ProbeResponse(200, 2, declaredTotalSize = 100L, firstBytes = byteArrayOf(0x50, 0x4B))
                    } else {
                        ProbeResponse(502, 0)
                    }
                }
            var capturedUrl = ""
            val starter =
                DownloadStarter { _, url, _, _, _ ->
                    capturedUrl = url
                    StartedDownload(0L, sizeVerified = true)
                }
            val downloader = SystemDownloader(starter, probe)
            val release = release("v1.0.0")
            val config =
                DownloadSourceConfig(
                    mode = DownloadSourceMode.AUTO,
                    mirrorPrefixes = listOf("https://gh-proxy.org", "https://gh.llkk.cc/", "https://ghfast.top/"),
                )
            val result = downloader.downloadRelease(release, config, assetSpec = spec)
            val success = assertIs<SystemDownloader.DownloadResult.Success>(result)
            assertEquals("github", success.source?.id)
            assertEquals("https://github.com/o/r/releases/download/v1.0.0/app-universal-release.apk", capturedUrl)
            assertEquals(4, success.probeResults.size)
            assertEquals(
                listOf(
                    "https://gh-proxy.org/https://github.com/o/r/releases/download/v1.0.0/app-universal-release.apk",
                    "https://gh.llkk.cc/https://github.com/o/r/releases/download/v1.0.0/app-universal-release.apk",
                    "https://ghfast.top/https://github.com/o/r/releases/download/v1.0.0/app-universal-release.apk",
                    "https://github.com/o/r/releases/download/v1.0.0/app-universal-release.apk",
                ),
                probed.sorted(),
            )
            assertFalse(success.probeResults.first().available)
            assertTrue(success.probeResults.last().available)
        }

    @Test
    fun downloaderSelectsMirrorWhenAvailable() =
        runBlocking<Unit> {
            var capturedUrl = ""
            var capturedDigest: String? = null
            val starter =
                DownloadStarter { _, url, _, digest, _ ->
                    capturedUrl = url
                    capturedDigest = digest
                    StartedDownload(7L, digestVerified = false, sizeVerified = true)
                }
            val downloader = SystemDownloader(starter, zipProbe)
            val release =
                release(
                    "v1.0.0",
                    assets =
                        listOf(
                            asset("app-x86_64-release.apk"),
                            asset("app-universal-release.apk", digest = "sha256:abc"),
                        ),
                )
            val config = DownloadSourceConfig(mode = DownloadSourceMode.AUTO, mirrorPrefixes = listOf("https://gh-proxy.org/", "https://gh.llkk.cc/"))
            val result = downloader.downloadRelease(release, config, assetSpec = spec)
            val success = assertIs<SystemDownloader.DownloadResult.Success>(result)
            assertEquals("app-universal-release.apk", success.fileName)
            assertEquals(7L, success.downloadId)
            assertEquals("sha256:abc", capturedDigest)
            assertEquals("https://gh-proxy.org/https://github.com/o/r/releases/download/v1.0.0/app-universal-release.apk", capturedUrl)
            assertEquals("gh-proxy.org", success.source?.label)
            assertEquals(3, success.probeResults.size)
        }

    @Test
    fun downloaderFallsBackToDirectWhenMirrorsUnavailable() =
        runBlocking<Unit> {
            var capturedUrl = ""
            val probe =
                DownloadProbe { url, _, _, _ ->
                    if (url.contains("gh-proxy.org")) {
                        throw java.io.IOException("connect timeout")
                    }
                    ProbeResponse(206, 2, declaredTotalSize = 100L, firstBytes = byteArrayOf(0x50, 0x4B))
                }
            val starter =
                DownloadStarter { _, url, _, _, _ ->
                    capturedUrl = url
                    StartedDownload(0L, sizeVerified = true)
                }
            val downloader = SystemDownloader(starter, probe)
            val config = DownloadSourceConfig(mode = DownloadSourceMode.AUTO, mirrorPrefixes = listOf("https://gh-proxy.org/"))
            val result = downloader.downloadRelease(release("v1.0.0"), config, assetSpec = spec)
            val success = assertIs<SystemDownloader.DownloadResult.Success>(result)
            assertEquals("https://github.com/o/r/releases/download/v1.0.0/app-universal-release.apk", capturedUrl)
            assertEquals("github", success.source?.id)
        }

    @Test
    fun downloaderRetriesNextAvailableSourceOnIntegrityFailure() =
        runBlocking<Unit> {
            val tried = mutableListOf<String>()
            val starter =
                DownloadStarter { _, url, _, _, _ ->
                    tried += url
                    if (url.contains("gh-proxy.org")) {
                        throw DownloadStartException(DownloadStartException.Kind.INTEGRITY, "摘要不匹配")
                    }
                    StartedDownload(0L, sizeVerified = true)
                }
            val downloader = SystemDownloader(starter, zipProbe)
            val config = DownloadSourceConfig(mode = DownloadSourceMode.AUTO, mirrorPrefixes = listOf("https://gh-proxy.org/", "https://ghfast.top/"))
            val result = downloader.downloadRelease(release("v1.0.0"), config, assetSpec = spec)
            val success = assertIs<SystemDownloader.DownloadResult.Success>(result)
            assertEquals("ghfast.top", success.source?.label)
            assertEquals(2, tried.size)
            assertEquals(1, success.attemptFailures.size)
        }

    @Test
    fun downloaderReturnsNoAssetWhenSpecDoesNotMatch() =
        runBlocking<Unit> {
            val downloader = SystemDownloader(unusedStarter, zipProbe)
            val result = downloader.downloadRelease(release("v1.0.0", assets = listOf(asset("app.dmg"))), assetSpec = spec)
            assertIs<SystemDownloader.DownloadResult.NoAsset>(result)
        }

    @Test
    fun downloaderRejectsInvalidProxyBeforeStarting() =
        runBlocking<Unit> {
            val downloader = SystemDownloader(unusedStarter, zipProbe)
            val result = downloader.downloadRelease(release("v1.0.0"), "not-a-url", assetSpec = spec)
            val error = assertIs<SystemDownloader.DownloadResult.Error>(result)
            assertEquals(SystemDownloader.DownloadFailureKind.INVALID_SOURCE, error.kind)
        }

    @Test
    fun probeEvaluatorChecksStatusSizeAndZipMagic() {
        val source = DownloadSource("github", "GitHub 直连", "https://github.com/a.apk", isMirror = false)
        val ok = SourceProbeEvaluator.evaluate(source, 100L, "a.apk", ProbeResponse(206, 2, 100L, byteArrayOf(0x50, 0x4B)), 10)
        assertTrue(ok.available)
        val html = SourceProbeEvaluator.evaluate(source, 100L, "a.apk", ProbeResponse(200, 5, 100L, "<html".toByteArray()), 10)
        assertFalse(html.available)
        val badStatus = SourceProbeEvaluator.evaluate(source, 100L, "a.apk", ProbeResponse(502, 2, 100L, byteArrayOf(0x50, 0x4B)), 10)
        assertFalse(badStatus.available)
        val sizeMismatch = SourceProbeEvaluator.evaluate(source, 100L, "a.apk", ProbeResponse(206, 2, 99L, byteArrayOf(0x50, 0x4B)), 10)
        assertFalse(sizeMismatch.available)
        val empty = SourceProbeEvaluator.evaluate(source, 100L, "a.apk", ProbeResponse(200, 0, 100L, ByteArray(0)), 10)
        assertFalse(empty.available)
        val unknownSize = SourceProbeEvaluator.evaluate(source, 100L, "a.apk", ProbeResponse(206, 2, null, byteArrayOf(0x50, 0x4B)), 10)
        assertTrue(unknownSize.available)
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

    @Test
    fun lenientDigestPolicy() {
        val dir = Files.createTempDirectory("digest-lenient").toFile()
        dir.deleteOnExit()
        val file = File(dir, "sample.bin")
        file.writeBytes("hello".toByteArray())
        file.deleteOnExit()
        val sha = DigestVerifier.sha256Hex(file)
        val verified = DigestVerifier.check(file, 5, "sha256:" + sha.uppercase())
        assertTrue(verified.valid)
        assertTrue(verified.sizeVerified)
        assertTrue(verified.digestVerified)
        val mismatch = DigestVerifier.check(file, 5, "sha256:" + "0".repeat(64))
        assertFalse(mismatch.valid)
        assertFalse(mismatch.digestVerified)
        val malformed = DigestVerifier.check(file, 5, "sha256:abc")
        assertTrue(malformed.valid)
        assertFalse(malformed.digestVerified)
        val unsupported = DigestVerifier.check(file, 5, "md5:" + "0".repeat(32))
        assertTrue(unsupported.valid)
        assertFalse(unsupported.digestVerified)
        val missing = DigestVerifier.check(file, 0, null)
        assertTrue(missing.valid)
        assertFalse(missing.sizeVerified)
        assertFalse(missing.digestVerified)
        val sizeMismatch = DigestVerifier.check(file, 6, null)
        assertFalse(sizeMismatch.valid)
        assertTrue(sizeMismatch.sizeVerified)
    }
}
