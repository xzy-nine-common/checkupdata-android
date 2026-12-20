package github.xzynine.checkupdata.download

import github.xzynine.checkupdata.asset.AssetSpec
import github.xzynine.checkupdata.internal.DownloadStarter
import github.xzynine.checkupdata.model.ReleaseInfo
import kotlinx.coroutines.CancellationException

/**
 * 发行包下载器。
 *
 * 平台差异经 [starter] 注入：Android 使用系统 DownloadManager，JVM 直接写入缓存目录。
 * 资产选择与下载地址归一化位于公共源集。
 */
class SystemDownloader internal constructor(
    private val starter: DownloadStarter,
) {
    /**
     * 下载发行包。
     *
     * @param proxyUrl 下载代理前缀；空白表示直连，非法地址返回 [DownloadResult.Error]
     * @param assetFilter 旧版自定义筛选；仅在未提供 [assetSpec] 时生效
     * @param assetSpec 平台资产规格；提供时按规格选择资产，未命中返回 [DownloadResult.NoAsset]
     */
    suspend fun downloadRelease(
        releaseInfo: ReleaseInfo,
        proxyUrl: String = "",
        assetFilter: ((ReleaseInfo.ReleaseAsset) -> Boolean)? = null,
        assetSpec: AssetSpec? = null,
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

        val resolvedUrl = DownloadUrl.resolve(proxyUrl, asset.browserDownloadUrl)
        if (resolvedUrl is DownloadUrl.Result.Invalid) {
            return DownloadResult.Error(
                message = resolvedUrl.message,
                fileName = asset.name,
                url = asset.browserDownloadUrl,
            )
        }
        val url = (resolvedUrl as DownloadUrl.Result.Ok).url
        return startDownload(asset, url)
    }

    private suspend fun startDownload(
        asset: ReleaseInfo.ReleaseAsset,
        url: String,
    ): DownloadResult =
        try {
            val downloadId = starter.start(asset.name, url, asset.size, asset.digest)
            DownloadResult.Success(downloadId, asset.name, asset.size, asset.digest)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DownloadResult.Error(
                message = "Failed to start download: " + (e.message ?: ""),
                exception = e,
                fileName = asset.name,
                url = url,
            )
        }

    sealed class DownloadResult {
        data class Success(
            val downloadId: Long,
            val fileName: String,
            val fileSize: Long,
            val digest: String? = null,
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
        ) : DownloadResult()
    }
}
