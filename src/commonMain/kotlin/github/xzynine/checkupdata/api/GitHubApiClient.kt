package github.xzynine.checkupdata.api

import github.xzynine.checkupdata.internal.HttpResult
import github.xzynine.checkupdata.internal.HttpTransport
import github.xzynine.checkupdata.internal.HttpTransportException
import github.xzynine.checkupdata.internal.optionalLongOrNull
import github.xzynine.checkupdata.internal.optionalStringOrNull
import github.xzynine.checkupdata.internal.parseJsonArray
import github.xzynine.checkupdata.internal.parseJsonObject
import github.xzynine.checkupdata.model.CheckUpdateConfig
import github.xzynine.checkupdata.model.ReleaseInfo
import github.xzynine.checkupdata.model.UpdateError
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** GitHub Release API 客户端；所有请求与错误映射位于公共源集，HTTP 传输由平台注入。 */
class GitHubApiClient internal constructor(
    private val config: CheckUpdateConfig,
    private val transport: HttpTransport,
) {
    /**
     * 拉取仓库发布列表。
     *
     * @return 成功时返回完整发布列表；失败时返回结构化错误
     */
    suspend fun fetchReleases(): ReleasesOutcome {
        val url = API_BASE_URL + "/repos/" + config.owner + "/" + config.repo + "/releases?per_page=100"
        val result = fetch(url)
        if (result is FetchOutcome.Failure) return ReleasesOutcome.Failure(result.error, result.exception)
        val body = (result as FetchOutcome.Success).result.body
        return try {
            ReleasesOutcome.Success(parseReleases(body))
        } catch (e: Exception) {
            ReleasesOutcome.Failure(UpdateError.Parse(e.message), e)
        }
    }

    /** 兼容入口：取最新正式发布，失败时返回 null。 */
    suspend fun getLatestRelease(): ReleaseInfo? {
        val url = API_BASE_URL + "/repos/" + config.owner + "/" + config.repo + "/releases/latest"
        val result = fetch(url)
        if (result !is FetchOutcome.Success) return null
        return parseRelease(result.result.body)
    }

    /** 兼容入口：取发布列表，失败时返回空列表。 */
    suspend fun getReleases(): List<ReleaseInfo> {
        val outcome = fetchReleases()
        return if (outcome is ReleasesOutcome.Success) outcome.releases else emptyList()
    }

    private suspend fun fetch(url: String): FetchOutcome {
        val result =
            try {
                transport.get(
                    url = url,
                    headers = buildHeaders(),
                    connectTimeoutMs = config.connectTimeout,
                    readTimeoutMs = config.readTimeout,
                )
            } catch (e: HttpTransportException) {
                val error =
                    when (e.kind) {
                        HttpTransportException.Kind.TIMEOUT -> UpdateError.Timeout
                        HttpTransportException.Kind.NETWORK -> UpdateError.Network(e.message)
                    }
                return FetchOutcome.Failure(error, e)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return FetchOutcome.Failure(UpdateError.Network(e.message), e)
            }
        if (result.isSuccessful) {
            if (result.body.isBlank()) {
                return FetchOutcome.Failure(UpdateError.Parse("响应体为空"), null)
            }
            return FetchOutcome.Success(result)
        }
        return FetchOutcome.Failure(mapHttpError(result), null)
    }

    private fun mapHttpError(result: HttpResult): UpdateError {
        val code = result.statusCode
        if (code == 403 || code == 429) {
            val retryAfter = result.header("Retry-After")?.trim()?.toLongOrNull()
            if (retryAfter != null) {
                return UpdateError.RateLimited(retryAfterSeconds = retryAfter)
            }
            val remaining = result.header("X-RateLimit-Remaining")?.trim()
            val reset = result.header("X-RateLimit-Reset")?.trim()?.toLongOrNull()
            if (remaining == "0") {
                return UpdateError.RateLimited(quotaExhausted = true, resetAtEpochSeconds = reset)
            }
            return UpdateError.RateLimited()
        }
        val detail =
            try {
                parseJsonObject(result.body).optionalStringOrNull("message")?.takeIf { it.isNotBlank() }
            } catch (e: Exception) {
                null
            }
        return UpdateError.Http(code, detail)
    }

    private fun buildHeaders(): Map<String, String> {
        val headers = mutableMapOf("Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2026-03-10")
        val token = config.githubToken
        if (!token.isNullOrEmpty()) {
            headers["Authorization"] = "Bearer " + token
        }
        return headers
    }

    private fun parseRelease(json: String): ReleaseInfo? =
        try {
            parseReleaseFromJson(parseJsonObject(json))
        } catch (e: Exception) {
            null
        }

    private fun parseReleases(json: String): List<ReleaseInfo> {
        val array: JsonArray = parseJsonArray(json)
        return array.indices.mapNotNull { index ->
            val obj = array[index] as? JsonObject ?: return@mapNotNull null
            parseReleaseFromJson(obj)
        }
    }

    private fun parseReleaseFromJson(obj: JsonObject): ReleaseInfo? =
        try {
            val id = obj.optionalLongOrNull("id") ?: return null
            val tagName = obj.optionalStringOrNull("tag_name") ?: return null
            val name = obj.optionalStringOrNull("name") ?: tagName
            val body = obj.optionalStringOrNull("body") ?: ""
            val htmlUrl = obj.optionalStringOrNull("html_url") ?: ""
            val publishedAt = obj.optionalStringOrNull("published_at")
            val isPrerelease = obj["prerelease"]?.let { readBool(it) } ?: false
            val isDraft = obj["draft"]?.let { readBool(it) } ?: false
            val assets = parseAssets(obj)

            ReleaseInfo(
                id = id,
                version = cleanVersion(tagName),
                versionTag = tagName,
                name = name,
                releaseNotes = body,
                htmlUrl = htmlUrl,
                publishedAt = publishedAt,
                isPrerelease = isPrerelease,
                isDraft = isDraft,
                assets = assets,
            )
        } catch (e: Exception) {
            null
        }

    private fun readBool(element: kotlinx.serialization.json.JsonElement): Boolean {
        val primitive = element as? kotlinx.serialization.json.JsonPrimitive ?: return false
        return primitive.content.equals("true", ignoreCase = true)
    }

    private fun parseAssets(obj: JsonObject): List<ReleaseInfo.ReleaseAsset> {
        val assetsArray: JsonArray = obj["assets"] as? JsonArray ?: return emptyList()
        return assetsArray.indices.mapNotNull { index ->
            val assetObj = assetsArray[index] as? JsonObject ?: return@mapNotNull null
            val assetName = assetObj.optionalStringOrNull("name") ?: return@mapNotNull null
            try {
                ReleaseInfo.ReleaseAsset(
                    id = assetObj.optionalLongOrNull("id") ?: 0L,
                    name = assetName,
                    contentType = assetObj.optionalStringOrNull("content_type") ?: "",
                    size = assetObj.optionalLongOrNull("size") ?: 0L,
                    downloadUrl = assetObj.optionalStringOrNull("url") ?: "",
                    browserDownloadUrl = assetObj.optionalStringOrNull("browser_download_url") ?: "",
                    state = assetObj.optionalStringOrNull("state") ?: "uploaded",
                    digest = assetObj.optionalStringOrNull("digest"),
                    createdAt = assetObj.optionalStringOrNull("created_at"),
                )
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun cleanVersion(tagName: String): String {
        var version = tagName
        if (version.startsWith("v", ignoreCase = true)) {
            version = version.substring(1)
        }
        return version
    }

    sealed class ReleasesOutcome {
        data class Success(
            val releases: List<ReleaseInfo>,
        ) : ReleasesOutcome()

        data class Failure(
            val error: UpdateError,
            val exception: Throwable?,
        ) : ReleasesOutcome()
    }

    private sealed class FetchOutcome {
        data class Success(
            val result: HttpResult,
        ) : FetchOutcome()

        data class Failure(
            val error: UpdateError,
            val exception: Throwable?,
        ) : FetchOutcome()
    }

    private companion object {
        private const val API_BASE_URL = "https://api.github.com"
    }
}
