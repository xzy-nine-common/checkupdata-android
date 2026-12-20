package github.xzynine.checkupdata

import github.xzynine.checkupdata.api.GitHubApiClient
import github.xzynine.checkupdata.api.GitHubApiService
import github.xzynine.checkupdata.asset.AssetSpec
import github.xzynine.checkupdata.download.SystemDownloader
import github.xzynine.checkupdata.internal.formatDateTime
import github.xzynine.checkupdata.internal.ioDispatcher
import github.xzynine.checkupdata.internal.nowMillis
import github.xzynine.checkupdata.model.CheckUpdateConfig
import github.xzynine.checkupdata.model.ReleaseInfo
import github.xzynine.checkupdata.model.UpdateError
import github.xzynine.checkupdata.model.UpdateResult
import github.xzynine.checkupdata.version.VersionComparator
import github.xzynine.checkupdata.version.VersionRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 更新检查入口。
 *
 * 检查始终请求 GitHub Release 列表，按 prerelease 标志分区：STABLE 只看正式发布，
 * PRERELEASE 只看预发布，LATEST 两者合并；人工把预发布转为正式后，下次检查自动归入正式渠道。
 * 平台差异经 [cacheRootDir]、[downloader] 与 [transport] 注入，逻辑全部位于公共源集。
 *
 * @param transport HTTP 传输；默认使用平台实现，测试可注入假传输
 */
class CheckUpdateManager internal constructor(
    private val cacheRootDir: String,
    private val downloader: SystemDownloader,
    private val transport: github.xzynine.checkupdata.internal.HttpTransport,
) {
    private val logBuilder = StringBuilder()

    private fun log(message: String) {
        val timestamp = formatDateTime(nowMillis())
        logBuilder.append("[").append(timestamp).append("] ").append(message).append("\n")
    }

    private fun getAndClearLog(): String {
        val log = logBuilder.toString()
        logBuilder.clear()
        return log
    }

    /**
     * 检查更新。
     *
     * @param rule 渠道规则
     * @param githubToken 可选 GitHub 令牌，仅发送给 GitHub API
     * @param useCache 已废弃且不再生效：检查路径不缓存结果，每次直接请求
     * @param assetSpec 平台资产规格；非空时只保留至少含一个兼容资产的发布
     * @param checkTimeoutMs 总检查超时；默认取 [CheckUpdateConfig.checkTimeout]
     * @return 结构化结果；任何请求或解析失败都返回 [UpdateResult.Error]，不会落入 [UpdateResult.NoUpdate]
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun checkUpdate(
        owner: String,
        repo: String,
        currentVersion: String,
        rule: VersionRule = VersionRule.STABLE,
        githubToken: String? = null,
        useCache: Boolean = true,
        assetSpec: AssetSpec? = null,
        checkTimeoutMs: Long? = null,
    ): UpdateResult =
        withContext(ioDispatcher) {
            log("开始检查更新: owner=" + owner + ", repo=" + repo + ", rule=" + rule)
            log("当前版本: " + currentVersion)
            val config =
                CheckUpdateConfig(
                    owner = owner,
                    repo = repo,
                    currentVersion = currentVersion,
                    githubToken = githubToken,
                )
            val apiService = GitHubApiService.create(config, transport)
            val totalTimeout = checkTimeoutMs ?: config.checkTimeout
            val outcome =
                try {
                    withTimeoutOrNull(totalTimeout) {
                        runCheck(apiService, currentVersion, rule, assetSpec)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("错误: " + (e.message ?: ""))
                    UpdateResult.Error(
                        message = UpdateError.Unknown(e.message).message,
                        exception = e,
                        errorLog = getAndClearLog(),
                        error = UpdateError.Unknown(e.message),
                    )
                }
            if (outcome != null) return@withContext outcome
            log("错误: 检查更新超时")
            UpdateResult.Error(
                message = UpdateError.Timeout.message,
                errorLog = getAndClearLog(),
                error = UpdateError.Timeout,
            )
        }

    private suspend fun runCheck(
        apiService: GitHubApiService,
        currentVersion: String,
        rule: VersionRule,
        assetSpec: AssetSpec?,
    ): UpdateResult {
        val outcome = apiService.fetchReleases()
        if (outcome is GitHubApiClient.ReleasesOutcome.Failure) {
            val error = outcome.error
            log("错误: " + error.message)
            return UpdateResult.Error(
                message = error.message,
                exception = outcome.exception,
                errorLog = getAndClearLog(),
                error = error,
            )
        }
        val releases = (outcome as GitHubApiClient.ReleasesOutcome.Success).releases
        log("获取到 " + releases.size + " 个发布")
        if (releases.isEmpty()) {
            log("错误: 未找到任何版本")
            return UpdateResult.Error(
                message = UpdateError.NoReleases.message,
                errorLog = getAndClearLog(),
                error = UpdateError.NoReleases,
            )
        }
        val filtered = VersionComparator.filterReleasesByRule(releases, rule)
        log("规则内剩余 " + filtered.size + " 个发布")
        val eligible =
            if (assetSpec != null) {
                filtered.filter { assetSpec.hasCompatibleAsset(it) }
            } else {
                filtered
            }
        if (filtered.isNotEmpty() && eligible.isEmpty()) {
            val latest = VersionComparator.getLatestReleaseInfo(filtered, VersionRule.LATEST)
            val error = UpdateError.NoCompatibleAsset(latest?.version)
            log("错误: " + error.message)
            return UpdateResult.Error(
                message = error.message,
                errorLog = getAndClearLog(),
                error = error,
            )
        }
        return processReleases(eligible, filtered, currentVersion, rule, assetSpec)
    }

    private fun processReleases(
        eligible: List<ReleaseInfo>,
        allReleases: List<ReleaseInfo>,
        currentVersion: String,
        rule: VersionRule,
        assetSpec: AssetSpec?,
    ): UpdateResult {
        val latestRelease =
            VersionComparator.findLatestRelease(
                releases = eligible,
                currentVersion = currentVersion,
                rule = VersionRule.LATEST,
                assetSpec = assetSpec,
            )
        return if (latestRelease != null) {
            log("发现新版本: " + latestRelease.version)
            val resultLog = getAndClearLog()
            UpdateResult.HasUpdate(
                releaseInfo = latestRelease,
                currentVersion = currentVersion,
                allReleases = eligible,
                errorLog = resultLog,
            )
        } else {
            val remoteReleaseInfo = VersionComparator.getLatestReleaseInfo(eligible, VersionRule.LATEST, assetSpec)
            val remoteVersion = remoteReleaseInfo?.version ?: "unknown"
            log("当前已是最新版本，远端版本: " + remoteVersion)
            val resultLog = getAndClearLog()
            UpdateResult.NoUpdate(
                currentVersion = currentVersion,
                remoteVersion = remoteVersion,
                releaseInfo = remoteReleaseInfo,
                allReleases = eligible,
                errorLog = resultLog,
            )
        }
    }

    /**
     * 下载发行包。
     *
     * @param assetSpec 平台资产规格；传入时按规格选择资产且不回退到任意资产
     * @param assetFilter 旧版自定义筛选；仅在未提供 [assetSpec] 时生效
     */
    suspend fun downloadRelease(
        releaseInfo: ReleaseInfo,
        proxyUrl: String = "",
        assetFilter: ((ReleaseInfo.ReleaseAsset) -> Boolean)? = null,
        assetSpec: AssetSpec? = null,
    ): SystemDownloader.DownloadResult = downloader.downloadRelease(releaseInfo, proxyUrl, assetFilter, assetSpec)

    /**
     * 按下载源配置下载发行包：先并行探测候选源，再优先从可用镜像下载并回落到可用直连。
     *
     * @param sourceConfig 下载源配置
     * @param assetFilter 旧版自定义筛选；仅在未提供 [assetSpec] 时生效
     * @param assetSpec 平台资产规格；传入时按规格选择资产且不回退到任意资产
     * @param onProgress 下载进度回调
     */
    suspend fun downloadRelease(
        releaseInfo: ReleaseInfo,
        sourceConfig: github.xzynine.checkupdata.download.DownloadSourceConfig,
        assetFilter: ((ReleaseInfo.ReleaseAsset) -> Boolean)? = null,
        assetSpec: AssetSpec? = null,
        onProgress: (Long, Long?) -> Unit = { _, _ -> },
    ): SystemDownloader.DownloadResult = downloader.downloadRelease(releaseInfo, sourceConfig, assetFilter, assetSpec, onProgress)

    /** 检查路径不缓存结果；保留空实现仅用于兼容。 */
    fun clearCache() {
        // 无结果缓存可清理
    }
}
