package github.xzynine.checkupdata.model

import github.xzynine.checkupdata.internal.formatDateTime

/**
 * 检查更新的结构化失败原因。
 *
 * [message] 是可直接展示给用户的说明；具体字段供调用方按类别处理。
 */
sealed class UpdateError {
    abstract val message: String

    /** 网络不可达或连接被中断。 */
    data class Network(
        val detail: String? = null,
    ) : UpdateError() {
        override val message: String
            get() = "网络不可用，请检查网络后重试"
    }

    /** 单次请求超时或检查总时长超时。 */
    data object Timeout : UpdateError() {
        override val message: String
            get() = "检查更新超时"
    }

    /**
     * GitHub API 限流。
     *
     * @property retryAfterSeconds 响应头 Retry-After 给出的等待秒数
     * @property quotaExhausted 是否为额度耗尽（X-RateLimit-Remaining 为 0）
     * @property resetAtEpochSeconds 额度重置的 Unix 秒时间戳
     */
    data class RateLimited(
        val retryAfterSeconds: Long? = null,
        val quotaExhausted: Boolean = false,
        val resetAtEpochSeconds: Long? = null,
    ) : UpdateError() {
        override val message: String
            get() =
                when {
                    retryAfterSeconds != null -> "GitHub API 请求受限，请在 " + retryAfterSeconds + " 秒后重试"
                    quotaExhausted && resetAtEpochSeconds != null ->
                        "GitHub API 请求额度已用完，请在 " + formatDateTime(resetAtEpochSeconds * 1000L) + " 后重试"
                    quotaExhausted -> "GitHub API 请求额度已用完，请稍后重试"
                    else -> "GitHub API 暂时限制请求，请稍后重试"
                }
    }

    /**
     * 其他非 2xx 响应。
     *
     * @property statusCode HTTP 状态码
     * @property detail GitHub 响应体中的 message 字段
     */
    data class Http(
        val statusCode: Int,
        val detail: String? = null,
    ) : UpdateError() {
        override val message: String
            get() =
                if (!detail.isNullOrBlank()) {
                    "获取新版本出错(" + statusCode + "): " + detail
                } else {
                    "获取新版本出错(" + statusCode + ")"
                }
    }

    /** 响应体不是预期的 JSON 结构。 */
    data class Parse(
        val detail: String? = null,
    ) : UpdateError() {
        override val message: String
            get() = if (!detail.isNullOrBlank()) "解析更新信息失败: " + detail else "解析更新信息失败"
    }

    /** 渠道内存在发布版本，但没有适配当前平台资产规格的安装包。 */
    data class NoCompatibleAsset(
        val version: String? = null,
    ) : UpdateError() {
        override val message: String
            get() = if (version != null) "版本 " + version + " 没有适配本平台的安装包" else "没有找到适配本平台的安装包"
    }

    /** 仓库没有任何发布版本。 */
    data object NoReleases : UpdateError() {
        override val message: String
            get() = "未找到任何发布版本"
    }

    /** 未归类的异常。 */
    data class Unknown(
        val detail: String? = null,
    ) : UpdateError() {
        override val message: String
            get() = if (!detail.isNullOrBlank()) "检查更新失败: " + detail else "检查更新失败"
    }
}
