package github.xzynine.checkupdata.internal

import github.xzynine.checkupdata.download.DigestVerifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

/**
 * JVM 侧下载：在 IO 调度器流式拉取到缓存目录下的 downloads 目录，响应协程取消。
 * 每次下载使用唯一临时文件，完成后按宽松策略校验大小与摘要，通过后原子替换目标文件。
 * 返回的 downloadId 在该平台无系统语义，固定为 0。
 */
internal class JvmDownloadStarter(
    private val cacheRootDir: String,
) : DownloadStarter {
    override suspend fun start(
        fileName: String,
        url: String,
        fileSize: Long,
        digest: String?,
        onProgress: (Long, Long?) -> Unit,
    ): StartedDownload =
        withContext(Dispatchers.IO) {
            val dir = File(cacheRootDir, "downloads")
            if (!dir.exists() && !dir.mkdirs()) {
                throw DownloadStartException(DownloadStartException.Kind.STORAGE, "无法创建下载目录: " + dir.absolutePath)
            }
            val safeName = sanitizeFileName(fileName)
            val target = File(dir, safeName)
            if (target.isFile) {
                val existing = DigestVerifier.check(target, fileSize, digest)
                if (existing.valid && (existing.digestVerified || existing.sizeVerified)) {
                    onProgress(target.length(), fileSize.takeIf { it > 0 })
                    return@withContext StartedDownload(0L, existing.digestVerified, existing.sizeVerified)
                }
            }
            val temp =
                try {
                    val prefix = (safeName + ".").let { if (it.length < 3) "dl_" + it else it }
                    File.createTempFile(prefix, ".part", dir)
                } catch (e: Exception) {
                    throw DownloadStartException(DownloadStartException.Kind.STORAGE, "无法创建临时文件: " + (e.message ?: ""), e)
                }
            val request = Request.Builder().url(url).build()
            val call = sharedClient.newCall(request)
            val job = currentCoroutineContext()[Job]
            val handle = job?.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val kind =
                            if (response.code >= 500 || response.code == 408 || response.code == 429) {
                                DownloadStartException.Kind.NETWORK
                            } else {
                                DownloadStartException.Kind.HTTP
                            }
                        throw DownloadStartException(kind, "HTTP " + response.code + " for " + url)
                    }
                    val body = response.body
                    val contentLength = body.contentLength().takeIf { it >= 0 }
                    val expectedTotal: Long? = if (fileSize > 0) fileSize else contentLength
                    var downloaded = 0L
                    onProgress(0L, expectedTotal)
                    try {
                        FileOutputStream(temp).use { output ->
                            body.byteStream().use { input ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    downloaded += read
                                    onProgress(downloaded, expectedTotal)
                                }
                            }
                        }
                    } catch (e: IOException) {
                        currentCoroutineContext().ensureActive()
                        if (e is java.io.FileNotFoundException || e.message?.contains("space", ignoreCase = true) == true) {
                            throw DownloadStartException(DownloadStartException.Kind.STORAGE, e.message ?: "写入失败", e)
                        }
                        throw DownloadStartException(DownloadStartException.Kind.NETWORK, e.message ?: "网络读取失败", e)
                    }
                    if (fileSize > 0 && temp.length() != fileSize) {
                        throw DownloadStartException(
                            DownloadStartException.Kind.INTEGRITY,
                            "下载文件大小不符: 期望 " + fileSize + "，实际 " + temp.length(),
                        )
                    }
                    val check = DigestVerifier.check(temp, fileSize, digest)
                    if (!check.valid) {
                        throw DownloadStartException(DownloadStartException.Kind.INTEGRITY, check.detail ?: "下载文件校验失败")
                    }
                    replaceAtomically(temp, target)
                    StartedDownload(0L, check.digestVerified, check.sizeVerified)
                }
            } catch (e: CancellationException) {
                temp.delete()
                throw e
            } catch (e: DownloadStartException) {
                temp.delete()
                throw e
            } catch (e: Exception) {
                temp.delete()
                throw DownloadStartException(DownloadStartException.Kind.NETWORK, e.message ?: "下载失败", e)
            } finally {
                handle?.dispose()
            }
        }

    private fun replaceAtomically(
        temp: File,
        target: File,
    ) {
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            throw DownloadStartException(DownloadStartException.Kind.STORAGE, "无法写入目标文件: " + (e.message ?: ""), e)
        }
    }

    private fun sanitizeFileName(fileName: String): String {
        val cleaned = fileName.substringAfterLast('/').substringAfterLast('\\').trim()
        val safe = cleaned.replace("..", "_").replace(Regex("[<>:\"|?*\\u0000-\\u001f]"), "_").trim('.')
        return safe.ifBlank { "download.bin" }
    }

    private companion object {
        val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }
}
