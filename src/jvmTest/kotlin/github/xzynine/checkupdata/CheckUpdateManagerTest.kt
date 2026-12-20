package github.xzynine.checkupdata

import github.xzynine.checkupdata.asset.AssetSpec
import github.xzynine.checkupdata.internal.HttpResult
import github.xzynine.checkupdata.internal.HttpTransportException
import github.xzynine.checkupdata.model.UpdateError
import github.xzynine.checkupdata.model.UpdateResult
import github.xzynine.checkupdata.version.VersionRule
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CheckUpdateManagerTest {
    private val androidSpec =
        AssetSpec(
            contentTypes = listOf("application/vnd.android.package-archive"),
            nameSuffixes = listOf(".apk"),
            excludedNameTokens = listOf("debug"),
            abis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86"),
        )

    private val mixedReleases =
        listOf(
            release("v2.170.2", prerelease = false),
            release("v2.171.0-rc.1", prerelease = true),
        )

    private fun manager(transport: github.xzynine.checkupdata.internal.HttpTransport): CheckUpdateManager {
        val tempDir = java.nio.file.Files.createTempDirectory("checkupdata-test").toFile()
        tempDir.deleteOnExit()
        return CheckUpdateManager(
            cacheRootDir = tempDir.absolutePath,
            downloader =
                github.xzynine.checkupdata.download.SystemDownloader(
                    github.xzynine.checkupdata.internal.DownloadStarter { _, _, _, _, _ -> github.xzynine.checkupdata.internal.StartedDownload(0L) },
                    github.xzynine.checkupdata.internal.DownloadProbe { _, _, _, _ -> github.xzynine.checkupdata.internal.ProbeResponse(200, 1) },
                ),
            transport = transport,
        )
    }

    @Test
    fun stableRuleOnlySeesOfficialReleases() =
        runBlocking<Unit> {
            val releases = mixedReleases
            val result = manager(FakeTransport { _, _ -> jsonResponse(releases) }).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.NoUpdate>(result)
            assertEquals("2.170.2", result.remoteVersion)
            assertEquals(listOf("2.170.2"), result.allReleases.map { it.version })
        }

    @Test
    fun latestRuleSeesPrerelease() =
        runBlocking<Unit> {
            val releases = mixedReleases
            val result = manager(FakeTransport { _, _ -> jsonResponse(releases) }).checkUpdate("o", "r", "2.170.2", VersionRule.LATEST)
            assertIs<UpdateResult.HasUpdate>(result)
            assertEquals("2.171.0-rc.1", result.releaseInfo.version)
            assertTrue(result.allReleases.any { it.version == "2.170.2" })
            assertTrue(result.allReleases.any { it.version == "2.171.0-rc.1" })
        }

    @Test
    fun prereleaseRuleOnlySeesPrerelease() =
        runBlocking<Unit> {
            val releases = mixedReleases
            val result = manager(FakeTransport { _, _ -> jsonResponse(releases) }).checkUpdate("o", "r", "2.170.2", VersionRule.PRERELEASE)
            assertIs<UpdateResult.HasUpdate>(result)
            assertEquals("2.171.0-rc.1", result.releaseInfo.version)
        }

    @Test
    fun convertingPrereleaseToOfficialMovesChannelWithoutCodeChange() =
        runBlocking<Unit> {
            val beta = release("v2.171.0", prerelease = true)
            val before = manager(FakeTransport { _, _ -> jsonResponse(listOf(beta)) }).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.NoUpdate>(before)
            val official = release("v2.171.0", prerelease = false)
            val after = manager(FakeTransport { _, _ -> jsonResponse(listOf(official)) }).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.HasUpdate>(after)
            assertEquals("2.171.0", after.releaseInfo.version)
        }

    @Test
    fun draftsAreExcluded() =
        runBlocking<Unit> {
            val releases =
                listOf(
                    release("v2.170.2", prerelease = false),
                    release("v2.171.0", prerelease = false, draft = true),
                )
            val result = manager(FakeTransport { _, _ -> jsonResponse(releases) }).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.NoUpdate>(result)
        }

    @Test
    fun releasesWithoutCompatibleAssetAreSkippedAndReported() =
        runBlocking<Unit> {
            val macOnly = release("v2.171.0", assets = listOf(asset("app.dmg", contentType = "application/octet-stream")))
            val transport = FakeTransport { _, _ -> jsonResponse(listOf(release("v2.170.2"), macOnly)) }
            val result = manager(transport).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE, assetSpec = androidSpec)
            assertIs<UpdateResult.NoUpdate>(result)
            assertEquals("2.170.2", result.remoteVersion)
            val onlyMac = FakeTransport { _, _ -> jsonResponse(listOf(macOnly)) }
            val error = manager(onlyMac).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE, assetSpec = androidSpec)
            assertIs<UpdateResult.Error>(error)
            assertIs<UpdateError.NoCompatibleAsset>(error.error)
        }

    @Test
    fun invalidVersionIsNotConsideredNewer() =
        runBlocking<Unit> {
            val weird = release("nightly-build")
            val result = manager(FakeTransport { _, _ -> jsonResponse(listOf(weird)) }).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.NoUpdate>(result)
        }

    @Test
    fun invalidCurrentVersionIsNotNewer() =
        runBlocking<Unit> {
            val result = manager(FakeTransport { _, _ -> jsonResponse(listOf(release("v2.171.0"))) }).checkUpdate("o", "r", "dev", VersionRule.STABLE)
            assertIs<UpdateResult.NoUpdate>(result)
        }

    @Test
    fun emptyReleaseListIsErrorNotNoUpdate() =
        runBlocking<Unit> {
            val result = manager(FakeTransport { _, _ -> jsonResponse(emptyList()) }).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.Error>(result)
            assertEquals(UpdateError.NoReleases, result.error)
        }

    @Test
    fun malformedJsonIsParseError() =
        runBlocking<Unit> {
            val transport = FakeTransport { _, _ -> HttpResult(200, emptyMap(), "not-json") }
            val result = manager(transport).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.Error>(result)
            assertIs<UpdateError.Parse>(result.error)
        }

    @Test
    fun blankBodyIsParseError() =
        runBlocking<Unit> {
            val transport = FakeTransport { _, _ -> HttpResult(200, emptyMap(), "") }
            val result = manager(transport).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.Error>(result)
            assertIs<UpdateError.Parse>(result.error)
        }

    @Test
    fun networkFailureIsStructuredError() =
        runBlocking<Unit> {
            val result = manager(transportFailure(HttpTransportException.Kind.NETWORK)).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.Error>(result)
            assertIs<UpdateError.Network>(result.error)
        }

    @Test
    fun timeoutFailureIsStructuredError() =
        runBlocking<Unit> {
            val result = manager(transportFailure(HttpTransportException.Kind.TIMEOUT)).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.Error>(result)
            assertEquals(UpdateError.Timeout, result.error)
        }

    @Test
    fun overallTimeoutReturnsTimeoutError() =
        runBlocking<Unit> {
            val slow =
                FakeTransport { _, _ ->
                    delay(5_000)
                    jsonResponse(listOf(release("v2.171.0")))
                }
            val result = manager(slow).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE, checkTimeoutMs = 100)
            assertIs<UpdateResult.Error>(result)
            assertEquals(UpdateError.Timeout, result.error)
        }

    @Test
    fun rateLimitRetryAfterIsReported() =
        runBlocking<Unit> {
            val transport =
                FakeTransport { _, _ ->
                    HttpResult(429, mapOf("Retry-After" to "90"), "")
                }
            val result = manager(transport).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.Error>(result)
            val error = assertIs<UpdateError.RateLimited>(result.error)
            assertEquals(90L, error.retryAfterSeconds)
            assertEquals("GitHub API 请求受限，请在 90 秒后重试", result.message)
        }

    @Test
    fun rateLimitQuotaResetIsReported() =
        runBlocking<Unit> {
            val transport =
                FakeTransport { _, _ ->
                    HttpResult(403, mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "1783936049"), "")
                }
            val result = manager(transport).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.Error>(result)
            val error = assertIs<UpdateError.RateLimited>(result.error)
            assertTrue(error.quotaExhausted)
            assertEquals(1783936049L, error.resetAtEpochSeconds)
            assertTrue(result.message.contains("GitHub API 请求额度已用完"))
            assertTrue(result.message.contains("后重试"))
        }

    @Test
    fun otherHttpErrorsKeepGithubMessage() =
        runBlocking<Unit> {
            val transport = FakeTransport { _, _ -> HttpResult(500, emptyMap(), "{\"message\":\"Internal Server Error\"}") }
            val result = manager(transport).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertIs<UpdateResult.Error>(result)
            val error = assertIs<UpdateError.Http>(result.error)
            assertEquals(500, error.statusCode)
            assertEquals("Internal Server Error", error.detail)
            assertEquals("获取新版本出错(500): Internal Server Error", result.message)
        }

    @Test
    fun githubTokenOnlySentToGithub() =
        runBlocking<Unit> {
            val transport = FakeTransport { _, _ -> jsonResponse(listOf(release("v2.170.2"))) }
            manager(transport).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE, githubToken = "secret")
            val request = transport.requests.single()
            assertTrue(request.first.startsWith("https://api.github.com/repos/o/r/releases"))
            assertEquals("Bearer secret", request.second["Authorization"])
            assertNotNull(request.second["X-GitHub-Api-Version"])
        }

    @Test
    fun noTokenOmitsAuthorizationHeader() =
        runBlocking<Unit> {
            val transport = FakeTransport { _, _ -> jsonResponse(listOf(release("v2.170.2"))) }
            manager(transport).checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertEquals(null, transport.requests.single().second["Authorization"])
        }

    @Test
    fun repeatedChecksAlwaysHitNetwork() =
        runBlocking<Unit> {
            val transport = FakeTransport { _, _ -> jsonResponse(listOf(release("v2.170.2"))) }
            val m = manager(transport)
            m.checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            m.checkUpdate("o", "r", "2.170.2", VersionRule.STABLE)
            assertEquals(2, transport.requests.size)
        }
}