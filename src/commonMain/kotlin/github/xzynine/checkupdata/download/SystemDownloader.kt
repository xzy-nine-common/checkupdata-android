package github.xzynine.checkupdata.download

import github.xzynine.checkupdata.asset.AssetSpec
import github.xzynine.checkupdata.internal.DownloadProbe
import github.xzynine.checkupdata.internal.DownloadStartException
import github.xzynine.checkupdata.internal.DownloadStarter
import github.xzynine.checkupdata.internal.StartedDownload
import github.xzynine.checkupdata.internal.nowMillis
import github.xzynine.checkupdata.internal.okHttpProbe
import github.xzynine.checkupdata.model.ReleaseInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 发行包下载器。
 *
 * 先并行探测全部候选源，再按优先级从可用源中选择下载源并启动平台下载。
 * 探测与启动均位于公共源集，平台差异经 [starter] 与 [probe] 注入。
 */
class SystemDownloader internal constructor(
    private val starter: DownloadStarter,
    private val probe: DownloadProbe,
) {
    /** 使用平台默认探测实现构造下载器。 */
    constructor(starter: DownloadStarter) : this(starter, okHttpProbe())

    /**
     * 兼容旧调用：空白代理等价 GitHub 直连，非空代理等价仅使用该镜像。
     *
     * @param proxyUrl 下载代理前缀；空白表示直连，非法地址返回 [DownloadResult.Error]
     */
    suspend fun downloadRelease(
        releaseInfo: ReleaseInfo,
        proxyUrl: String = "",
        assetFilter: ((ReleaseInfo.ReleaseAsset) -> Boolean)? = null,
        assetSpec: AssetSpec? = null,
    ): DownloadResult {
        val config =
            if (proxyUrl.isBlank()) {
                DownloadSourceConfig(mode = DownloadSourceMode.GITHUB)
            } else {
                DownloadSourceConfig(mode = DownloadSourceMode.MIRROR, mirrorPrefixes = listOf(proxyUrl))
            }
        return downloadRelease(releaseInfo, config, assetFilter, assetSpec)
    }

    /**
     * 下载发行包：并行探测候选源，优先选择可用镜像，全部镜像不可用时回落到可用直连。
     *
     * @param sourceConfig 下载源配置
     * @param assetFilter 旧版自定义筛选；仅在未提供 [assetSpec] 时生效
     * @param assetSpec 平台资产规格；提供时按规格选择资产，未命中返回 [DownloadResult.NoAsset]
     * @param onProgress 下载进度回调；探测阶段不回调
     */
    suspend fun downloadRelease(
        releaseInfo: ReleaseInfo,
        sourceConfig: DownloadSourceConfig,
        assetFilter: ((ReleaseInfo.ReleaseAsset) -> Boolean)? = null,
        assetSpec: AssetSpec? = null,
        onProgress: (Long, Long?) -> Unit = { _, _ -> },
    ): DownloadResult {
        val asset =
            when {
                assetSpec != null -> assetSpec.select(releaseInfo.assets)
                assetFilter != null -> releaseInfo.assets.firstOrNull(assetFilter)
                else -> releaseInfo.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) } ?: releaseInfo.assets.firstOrNull()
            }

        if (asset == null) {
            return DownloadResult.NoAsset(
                message = "No matching asset found",
                availableAssets = releaseInfo.assets.map { it.name },
            )
        }
        if (asset.browserDownloadUrl.isBlank()) {
            return DownloadResult.Error(
                message = "资产缺少下载地址",
                fileName = asset.name,
                url = asset.browserDownloadUrl,
            )
        }

        val resolved = DownloadSourceResolver.resolve(asset.browserDownloadUrl, sourceConfig)
        if (resolved is DownloadSourceResolver.Result.Invalid) {
            return DownloadResult.Error(
                message = resolved.message,
                fileName = asset.name,
                url = asset.browserDownloadUrl,
                kind = DownloadFailureKind.INVALID_SOURCE,
            )
        }
        val sources = (resolved as DownloadSourceResolver.Result.Ok).sources

        val probes = probeAll(sources, asset, sourceConfig)
        val available = probes.filter { it.available }.map { it.source }
        if (available.isEmpty()) {
            val detail = probes.joinToString("; ") { it.source.label + ": " + (it.detail ?: "不可用") }
            return DownloadResult.Error(
                message = "没有可用的下载源（" + detail + "）",
                fileName = asset.name,
                url = asset.browserDownloadUrl,
                probeResults = probes,
                kind = DownloadFailureKind.NO_AVAILABLE_SOURCE,
            )
        }

        return startFromAvailable(asset, probes, available, onProgress)
    }

    private suspend fun probeAll(
        sources: List<DownloadSource>,
        asset: ReleaseInfo.ReleaseAsset,
        config: DownloadSourceConfig,
    ): List<SourceProbeResult> =
        coroutineScope {
            sources
                .map { source ->
                    async { probeOne(source, asset, config) }
                }.awaitAll()
        }

    private suspend fun probeOne(
        source: DownloadSource,
        asset: ReleaseInfo.ReleaseAsset,
        config: DownloadSourceConfig,
    ): SourceProbeResult {
        val startedAt = nowMillis()
        return try {
            val response =
                withTimeoutOrNull(config.probeTimeoutMs) {
                    probe.probe(
                        url = source.url,
                        maxBytes = config.probeBytes,
                        connectTimeoutMs = config.connectTimeoutMs,
                        readTimeoutMs = config.readTimeoutMs,
                    )
                }
            val latency = nowMillis() - startedAt
            if (response == null) {
                SourceProbeEvaluator.unavailable(source, latencyMs = latency, detail = "探测超时")
            } else {
                SourceProbeEvaluator.evaluate(source, asset.size, asset.name, response, latency)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val latency = nowMillis() - startedAt
            val message = e.message?.takeIf { it.isNotBlank() } ?: "连接失败"
            SourceProbeEvaluator.unavailable(source, latencyMs = latency, detail = message)
        }
    }

    private suspend fun startFromAvailable(
        asset: ReleaseInfo.ReleaseAsset,
        probes: List<SourceProbeResult>,
        available: List<DownloadSource>,
        onProgress: (Long, Long?) -> Unit,
    ): DownloadResult {
        val failures = mutableListOf<DownloadAttemptFailure>()
        for (source in available) {
            try {
                val started: StartedDownload =
                    starter.start(asset.name, source.url, asset.size, asset.digest, onProgress)
                return DownloadResult.Success(
                    downloadId = started.downloadId,
                    fileName = asset.name,
                    fileSize = asset.size,
                    digest = asset.digest,
                    source = source,
                    digestVerified = started.digestVerified,
                    sizeVerified = started.sizeVerified,
                    probeResults = probes,
                    attemptFailures = failures.toList(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: DownloadStartException) {
                failures += DownloadAttemptFailure(source, e.message ?: "下载失败")
                if (e.kind == DownloadStartException.Kind.STORAGE) {
                    return DownloadResult.Error(
                        message = "下载失败: " + (e.message ?: "存储写入失败"),
                        exception = e,
                        fileName = asset.name,
                        url = source.url,
                        source = source,
                        probeResults = probes,
                        attemptFailures = failures.toList(),
                        kind = DownloadFailureKind.STORAGE,
                    )
                }
            } catch (e: Exception) {
                failures += DownloadAttemptFailure(source, e.message ?: "下载失败")
            }
        }
        val detail = failures.joinToString("; ") { it.source.label + ": " + it.message }
        return DownloadResult.Error(
            message = "所有可用下载源均下载失败（" + detail + "）",
            exception = null,
            fileName = asset.name,
            url = available.lastOrNull()?.url,
            source = available.lastOrNull(),
            probeResults = probes,
            attemptFailures = failures.toList(),
            kind = DownloadFailureKind.ALL_ATTEMPTS_FAILED,
        )
    }

    /** 下载失败分类。 */
    enum class DownloadFailureKind {
        INVALID_SOURCE,
        NO_AVAILABLE_SOURCE,
        STORAGE,
        ALL_ATTEMPTS_FAILED,
    }

    sealed class DownloadResult {
        data class Success(
            val downloadId: Long,
            val fileName: String,
            val fileSize: Long,
            val digest: String? = null,
            val source: DownloadSource? = null,
            val digestVerified: Boolean = false,
            val sizeVerified: Boolean = false,
            val probeResults: List<SourceProbeResult> = emptyList(),
            val attemptFailures: List<DownloadAttemptFailure> = emptyList(),
        ) : DownloadResult()

        data class NoAsset(
            val message: String,
            val availableAssets: List<String>,
        ) : DownloadResult()

        data class Error(
            val message: String,
            val exception: Throwable? = null,
            val fileName: String? = null,
            val url: String? = null,
            val source: DownloadSource? = null,
            val probeResults: List<SourceProbeResult> = emptyList(),
            val attemptFailures: List<DownloadAttemptFailure> = emptyList(),
            val kind: DownloadFailureKind? = null,
        ) : DownloadResult()
    }
}
