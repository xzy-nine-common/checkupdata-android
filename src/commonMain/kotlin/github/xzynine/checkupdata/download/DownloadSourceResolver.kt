package github.xzynine.checkupdata.download

/** 按配置生成候选下载源，保持优先级顺序并去重。 */
internal object DownloadSourceResolver {
    sealed class Result {
        data class Ok(
            val sources: List<DownloadSource>,
        ) : Result()

        data class Invalid(
            val message: String,
        ) : Result()
    }

    fun resolve(
        assetUrl: String,
        config: DownloadSourceConfig,
    ): Result {
        if (config.probeBytes <= 0) return Result.Invalid("探测字节数必须大于 0")
        if (config.connectTimeoutMs <= 0 || config.readTimeoutMs <= 0 || config.probeTimeoutMs <= 0) {
            return Result.Invalid("探测超时必须大于 0")
        }
        val mirrors = mutableListOf<DownloadSource>()
        val seen = mutableSetOf<String>()
        for (raw in config.mirrorPrefixes) {
            if (raw.isBlank()) continue
            val error = DownloadUrl.validateProxy(raw)
            if (error != null) return Result.Invalid(error)
            val prefix = DownloadUrl.normalizeProxy(raw)
            if (!seen.add(prefix)) continue
            val resolved = DownloadUrl.resolve(prefix, assetUrl)
            val url =
                when (resolved) {
                    is DownloadUrl.Result.Ok -> resolved.url
                    is DownloadUrl.Result.Invalid -> return Result.Invalid(resolved.message)
                }
            mirrors +=
                DownloadSource(
                    id = "mirror:" + prefix,
                    label = prefix.substringAfter("://").substringBefore("/").ifBlank { prefix },
                    url = url,
                    isMirror = true,
                )
        }
        val direct =
            DownloadSource(
                id = "github",
                label = "GitHub 直连",
                url = assetUrl,
                isMirror = false,
            )
        val sources =
            when (config.mode) {
                DownloadSourceMode.GITHUB -> listOf(direct)
                DownloadSourceMode.MIRROR -> {
                    if (mirrors.isEmpty()) return Result.Invalid("未配置下载镜像")
                    mirrors
                }
                DownloadSourceMode.AUTO -> mirrors + direct
            }
        return Result.Ok(sources)
    }
}
