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

/**
 * 启动平台下载。
 *
 * @param digest 可选 GitHub 资产摘要（形如 `sha256:<hex>`）；平台支持时在完成后校验
 * @return 平台下载标识；JVM 在 IO 调度器写入文件并校验后固定返回 0
 */
fun interface DownloadStarter {
    suspend fun start(
        fileName: String,
        url: String,
        fileSize: Long,
        digest: String?,
    ): Long
}
