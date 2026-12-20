package github.xzynine.checkupdata.download

/** 下载源选择模式。 */
enum class DownloadSourceMode {
    /** 优先使用可用镜像，镜像全部不可用时回落到 GitHub 直连。 */
    AUTO,

    /** 只使用 GitHub 直连。 */
    GITHUB,

    /** 只使用配置的镜像，不回连 GitHub。 */
    MIRROR,
}

/**
 * 下载源配置。
 *
 * @property mode 源选择模式
 * @property mirrorPrefixes 镜像前缀，按优先级排列；库内不内置任何镜像域名
 * @property connectTimeoutMs 单源探测连接超时
 * @property readTimeoutMs 单源探测读取超时
 * @property probeTimeoutMs 单源探测总超时
 * @property probeBytes 单源探测最多读取的安装包字节数
 */
data class DownloadSourceConfig(
    val mode: DownloadSourceMode = DownloadSourceMode.AUTO,
    val mirrorPrefixes: List<String> = emptyList(),
    val connectTimeoutMs: Long = 3000,
    val readTimeoutMs: Long = 5000,
    val probeTimeoutMs: Long = 6000,
    val probeBytes: Int = 64 * 1024,
)

/** 一个候选下载源。 */
data class DownloadSource(
    val id: String,
    val label: String,
    val url: String,
    val isMirror: Boolean,
)

/** 单个候选源的探测结果。 */
data class SourceProbeResult(
    val source: DownloadSource,
    val available: Boolean,
    val statusCode: Int? = null,
    val latencyMs: Long? = null,
    val detail: String? = null,
)

/** 探测通过后实际启动下载时的单源失败记录。 */
data class DownloadAttemptFailure(
    val source: DownloadSource,
    val message: String,
)
