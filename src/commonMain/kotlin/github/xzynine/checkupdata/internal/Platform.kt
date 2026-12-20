package github.xzynine.checkupdata.internal

import kotlinx.coroutines.CoroutineDispatcher

internal expect val ioDispatcher: CoroutineDispatcher

internal expect fun nowMillis(): Long

internal expect fun formatDateTime(epochMillis: Long): String

internal expect fun readTextFile(path: String): String?

internal expect fun writeTextFile(
    path: String,
    text: String,
): Boolean

internal expect fun deleteFileIfExists(path: String): Boolean

internal expect fun makeDirectories(path: String): Boolean

internal expect fun joinPath(
    parent: String,
    child: String,
): String

/** 平台提供的 HTTP 传输实现。 */
internal expect fun okHttpTransport(): HttpTransport

/** 平台提供的下载源探测实现。 */
internal expect fun okHttpProbe(): DownloadProbe

/**
 * 启动平台下载。
 *
 * @param digest 可选 GitHub 资产摘要（形如 `sha256:<hex>`）；合法摘要必须匹配，其余跳过并标记未校验
 * @param onProgress 已下载字节数与总字节数；总字节数未知时为 null
 * @return 下载完成并通过宽松校验后的结果；平台实现须在完整落盘并校验后才返回
 */
fun interface DownloadStarter {
    suspend fun start(
        fileName: String,
        url: String,
        fileSize: Long,
        digest: String?,
        onProgress: (Long, Long?) -> Unit,
    ): StartedDownload
}
