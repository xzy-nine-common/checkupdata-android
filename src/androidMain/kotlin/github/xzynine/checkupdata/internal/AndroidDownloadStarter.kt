package github.xzynine.checkupdata.internal

import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import android.os.Environment
import androidx.core.net.toUri
import github.xzynine.checkupdata.download.DigestVerifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.io.File

/**
 * Android 下载：交给系统 DownloadManager 写入公共下载目录，并跟踪到完成或失败。
 *
 * 完成后通过 DownloadManager 返回的内容 URI 校验大小与摘要，通过宽松策略才返回成功；
 * 失败或取消时移除任务并尽力清理落盘文件。
 */
internal class AndroidDownloadStarter(
    private val context: Context,
) : DownloadStarter {
    private val downloadManager: DownloadManager by lazy {
        context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    }

    override suspend fun start(
        fileName: String,
        url: String,
        fileSize: Long,
        digest: String?,
        onProgress: (Long, Long?) -> Unit,
    ): StartedDownload {
        val downloadId =
            try {
                enqueue(fileName, url)
            } catch (e: SecurityException) {
                throw DownloadStartException(DownloadStartException.Kind.STORAGE, "没有写入公共下载目录的权限: " + (e.message ?: ""), e)
            } catch (e: Exception) {
                throw DownloadStartException(DownloadStartException.Kind.UNKNOWN, "无法启动系统下载: " + (e.message ?: ""), e)
            }
        return try {
            val status = awaitFinished(downloadId, onProgress)
            if (status != DownloadManager.STATUS_SUCCESSFUL) {
                val reason = queryFailureReason(downloadId)
                downloadManager.remove(downloadId)
                val kind =
                    if (reason == DownloadManager.ERROR_INSUFFICIENT_SPACE) {
                        DownloadStartException.Kind.STORAGE
                    } else {
                        DownloadStartException.Kind.NETWORK
                    }
                throw DownloadStartException(kind, "系统下载失败: " + describeReason(reason))
            }
            val check = verifyDownloaded(downloadId, fileSize, digest)
            if (!check.valid) {
                downloadManager.remove(downloadId)
                throw DownloadStartException(DownloadStartException.Kind.INTEGRITY, check.detail ?: "下载文件校验失败")
            }
            StartedDownload(downloadId, check.digestVerified, check.sizeVerified)
        } catch (e: CancellationException) {
            downloadManager.remove(downloadId)
            cleanupLocalFile(downloadId)
            throw e
        } catch (e: DownloadStartException) {
            throw e
        } catch (e: Exception) {
            downloadManager.remove(downloadId)
            throw DownloadStartException(DownloadStartException.Kind.UNKNOWN, e.message ?: "系统下载异常", e)
        }
    }

    private fun enqueue(
        fileName: String,
        url: String,
    ): Long {
        val request =
            DownloadManager.Request(url.toUri()).apply {
                setTitle(fileName)
                setDescription(url)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
            }
        return downloadManager.enqueue(request)
    }

    private suspend fun awaitFinished(
        downloadId: Long,
        onProgress: (Long, Long?) -> Unit,
    ): Int =
        withContext(Dispatchers.IO) {
            while (true) {
                coroutineContext.ensureActive()
                val snapshot = query(downloadId) ?: throw IllegalStateException("系统下载任务不存在")
                onProgress(snapshot.downloaded, snapshot.total.takeIf { it > 0 })
                when (snapshot.status) {
                    DownloadManager.STATUS_SUCCESSFUL, DownloadManager.STATUS_FAILED -> return@withContext snapshot.status
                }
                delay(500)
            }
            @Suppress("UNREACHABLE_CODE")
            DownloadManager.STATUS_FAILED
        }

    private data class Snapshot(
        val status: Int,
        val downloaded: Long,
        val total: Long,
    )

    private fun query(downloadId: Long): Snapshot? {
        val query = DownloadManager.Query().setFilterById(downloadId)
        downloadManager.query(query).use { cursor: Cursor ->
            if (!cursor.moveToFirst()) return null
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            return Snapshot(status, downloaded, total)
        }
    }

    private fun queryFailureReason(downloadId: Long): Int {
        val query = DownloadManager.Query().setFilterById(downloadId)
        downloadManager.query(query).use { cursor ->
            if (!cursor.moveToFirst()) return DownloadManager.ERROR_UNKNOWN
            val column = cursor.getColumnIndex(DownloadManager.COLUMN_REASON)
            return if (column >= 0) cursor.getInt(column) else DownloadManager.ERROR_UNKNOWN
        }
    }

    private fun describeReason(reason: Int): String =
        when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "存储空间不足"
            DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "文件已存在"
            DownloadManager.ERROR_FILE_ERROR -> "文件写入失败"
            DownloadManager.ERROR_HTTP_DATA_ERROR -> "网络数据错误"
            DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "HTTP 响应异常"
            DownloadManager.ERROR_UNKNOWN -> "未知错误"
            else -> "错误码 " + reason
        }

    private fun verifyDownloaded(
        downloadId: Long,
        fileSize: Long,
        digest: String?,
    ): DigestVerifier.CheckResult {
        val uri = downloadManager.getUriForDownloadedFile(downloadId) ?: throw IllegalStateException("无法读取已下载文件")
        val inputStream =
            context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法打开已下载文件")
        val inspection = inputStream.use { DigestVerifier.inspect(it) }
        return DigestVerifier.check(inspection, fileSize, digest)
    }

    private fun cleanupLocalFile(downloadId: Long) {
        try {
            downloadManager.getUriForDownloadedFile(downloadId)?.let { uri ->
                if (uri.scheme == "file") {
                    File(uri.path ?: return).delete()
                }
            }
        } catch (_: Exception) {
            // 清理是尽力而为，不掩盖取消结果
        }
    }
}
