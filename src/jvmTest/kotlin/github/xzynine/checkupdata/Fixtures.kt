package github.xzynine.checkupdata

import github.xzynine.checkupdata.internal.HttpResult
import github.xzynine.checkupdata.internal.HttpTransport
import github.xzynine.checkupdata.internal.HttpTransportException
import github.xzynine.checkupdata.model.ReleaseInfo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun asset(
    name: String,
    contentType: String = "application/vnd.android.package-archive",
    size: Long = 100L,
    state: String = "uploaded",
    digest: String? = null,
    url: String = "https://github.com/o/r/releases/download/v1.0.0/" + name,
): ReleaseInfo.ReleaseAsset =
    ReleaseInfo.ReleaseAsset(
        id = name.hashCode().toLong(),
        name = name,
        contentType = contentType,
        size = size,
        downloadUrl = "https://api.github.com/repos/o/r/releases/assets/" + name.hashCode(),
        browserDownloadUrl = url,
        state = state,
        digest = digest,
        createdAt = "2026-01-01T00:00:00Z",
    )

internal fun release(
    version: String,
    prerelease: Boolean = false,
    draft: Boolean = false,
    assets: List<ReleaseInfo.ReleaseAsset> = listOf(asset("app-universal-release.apk")),
): ReleaseInfo =
    ReleaseInfo(
        id = version.hashCode().toLong(),
        version = version.removePrefix("v"),
        versionTag = if (version.startsWith("v")) version else "v" + version,
        name = "Release " + version,
        releaseNotes = "notes",
        htmlUrl = "https://github.com/o/r/releases/tag/" + version,
        publishedAt = "2026-01-01T00:00:00Z",
        isPrerelease = prerelease,
        isDraft = draft,
        assets = assets,
    )

/** 假传输：按 URL 返回预置响应，并记录请求头。 */
internal class FakeTransport(
    private val handler: suspend (url: String, headers: Map<String, String>) -> HttpResult,
) : HttpTransport {
    val requests = mutableListOf<Pair<String, Map<String, String>>>()

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        connectTimeoutMs: Long,
        readTimeoutMs: Long,
    ): HttpResult {
        requests += url to headers
        return handler(url, headers)
    }
}

/** 把测试发布对象渲染为 GitHub Release API 的线上 JSON 字段名。 */
internal fun githubReleaseJson(release: ReleaseInfo): JsonObject =
    buildJsonObject {
        put("id", release.id)
        put("tag_name", release.versionTag)
        put("name", release.name)
        put("body", release.releaseNotes)
        put("html_url", release.htmlUrl)
        put("published_at", release.publishedAt)
        put("prerelease", release.isPrerelease)
        put("draft", release.isDraft)
        put(
            "assets",
            buildJsonArray {
                release.assets.forEach { a ->
                    add(
                        buildJsonObject {
                            put("id", a.id)
                            put("name", a.name)
                            put("content_type", a.contentType)
                            put("size", a.size)
                            put("url", a.downloadUrl)
                            put("browser_download_url", a.browserDownloadUrl)
                            put("state", a.state)
                            a.digest?.let { put("digest", it) }
                            a.createdAt?.let { put("created_at", it) }
                        },
                    )
                }
            },
        )
    }

internal fun jsonResponse(
    releases: List<ReleaseInfo>,
    statusCode: Int = 200,
    headers: Map<String, String> = emptyMap(),
): HttpResult {
    val array: JsonArray = JsonArray(releases.map { githubReleaseJson(it) })
    return HttpResult(statusCode, headers, array.toString())
}

internal fun transportFailure(kind: HttpTransportException.Kind): HttpTransport =
    HttpTransport { _, _, _, _ -> throw HttpTransportException(kind, "simulated " + kind) }
