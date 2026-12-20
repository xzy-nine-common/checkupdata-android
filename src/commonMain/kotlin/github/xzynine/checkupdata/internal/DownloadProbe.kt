package github.xzynine.checkupdata.internal

/** 平台二进制探测响应；只包含安装包开头片段，不整包读入内存。 */
class ProbeResponse(
    val statusCode: Int,
    val bytesRead: Int,
    val declaredTotalSize: Long? = null,
    val firstBytes: ByteArray = ByteArray(0),
    val finalUrl: String = "",
)

/** 平台下载源探测：读取安装包开头片段以确认可访问且可下载。 */
fun interface DownloadProbe {
    suspend fun probe(
        url: String,
        maxBytes: Int,
        connectTimeoutMs: Long,
        readTimeoutMs: Long,
    ): ProbeResponse
}

/** 下载启动失败的结构化分类，供下载器决定是否切换候选源。 */
class DownloadStartException(
    val kind: Kind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Kind {
        NETWORK,
        HTTP,
        INTEGRITY,
        STORAGE,
        UNKNOWN,
    }
}

/** 平台下载完成后的结果；仅在文件已落盘并通过宽松校验后返回。 */
data class StartedDownload(
    val downloadId: Long,
    val digestVerified: Boolean = false,
    val sizeVerified: Boolean = false,
)
