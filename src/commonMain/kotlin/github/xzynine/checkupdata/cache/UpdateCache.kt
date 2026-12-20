package github.xzynine.checkupdata.cache

/**
 * 检查结果缓存已停用：手动检查每次直接请求 GitHub，避免过期缓存延迟新版本可见。
 *
 * 保留类型与空实现仅用于兼容既有调用方，不再读写任何文件。
 */
@Deprecated("检查路径不再缓存结果；保留空实现仅用于兼容", ReplaceWith(""))
object UpdateCache {
    suspend fun saveCache(
        cacheRootDir: String,
        owner: String,
        repo: String,
        releases: List<github.xzynine.checkupdata.model.ReleaseInfo>,
        errorLog: String? = null,
    ) = Unit

    suspend fun loadCache(
        cacheRootDir: String,
        owner: String,
        repo: String,
    ): CachedData? = null

    fun clearCache(cacheRootDir: String) = Unit

    data class CachedData(
        val owner: String,
        val repo: String,
        val cachedAt: Long,
        val releases: List<github.xzynine.checkupdata.model.ReleaseInfo>,
        val errorLog: String?,
    ) {
        val cachedAtFormatted: String
            get() = ""
    }
}
