package github.xzynine.checkupdata.download

/**
 * 下载地址归一化：校验代理前缀并保证拼接幂等。
 *
 * 代理前缀必须为 http/https 且以斜杠结尾；已带前缀的地址不重复包装。
 */
object DownloadUrl {
    sealed class Result {
        data class Ok(
            val url: String,
        ) : Result()

        data class Invalid(
            val message: String,
        ) : Result()
    }

    /** 规范化代理前缀；空白表示直连，返回空串。 */
    fun normalizeProxy(proxyUrl: String): String {
        val trimmed = proxyUrl.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.endsWith("/")) trimmed else trimmed + "/"
    }

    /** 校验代理前缀格式；合法或空白返回 null，否则返回原因。 */
    fun validateProxy(proxyUrl: String): String? {
        val trimmed = proxyUrl.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return "代理地址必须以 http:// 或 https:// 开头"
        }
        val rest = trimmed.substringAfter("://").substringBefore("/")
        if (rest.isEmpty() || rest.contains(" ") || rest.contains("\t") || rest.contains("\n")) {
            return "代理地址缺少主机名"
        }
        return null
    }

    /** 把代理前缀应用到下载地址；空白代理返回原地址。 */
    fun resolve(
        proxyUrl: String,
        downloadUrl: String,
    ): Result {
        val error = validateProxy(proxyUrl)
        if (error != null) return Result.Invalid(error)
        val prefix = normalizeProxy(proxyUrl)
        if (prefix.isEmpty()) return Result.Ok(downloadUrl)
        if (downloadUrl.startsWith(prefix)) return Result.Ok(downloadUrl)
        return Result.Ok(prefix + downloadUrl)
    }
}
