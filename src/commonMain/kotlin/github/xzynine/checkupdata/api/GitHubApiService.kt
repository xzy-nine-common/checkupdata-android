package github.xzynine.checkupdata.api

import github.xzynine.checkupdata.internal.HttpTransport
import github.xzynine.checkupdata.internal.okHttpTransport
import github.xzynine.checkupdata.model.CheckUpdateConfig
import github.xzynine.checkupdata.model.ReleaseInfo

/** GitHub Release API 抽象，供检查内核与测试替换。 */
interface GitHubApiService {
    suspend fun getLatestRelease(): ReleaseInfo?

    suspend fun getReleases(): List<ReleaseInfo>

    /** 拉取完整发布列表并返回结构化结果。 */
    suspend fun fetchReleases(): GitHubApiClient.ReleasesOutcome = GitHubApiClient.ReleasesOutcome.Success(getReleases())

    companion object {
        fun create(
            config: CheckUpdateConfig,
            transport: HttpTransport = okHttpTransport(),
        ): GitHubApiService = GitHubApiServiceImpl(config, transport)
    }
}

private class GitHubApiServiceImpl(
    config: CheckUpdateConfig,
    transport: HttpTransport,
) : GitHubApiService {
    private val client = GitHubApiClient(config, transport)

    override suspend fun getLatestRelease(): ReleaseInfo? = client.getLatestRelease()

    override suspend fun getReleases(): List<ReleaseInfo> = client.getReleases()

    override suspend fun fetchReleases(): GitHubApiClient.ReleasesOutcome = client.fetchReleases()
}
