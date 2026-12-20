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

/**
 * JVM 侧下载：在 IO 调度器流式拉取到缓存目录下的 downloads 目录，响应协程取消。
 * 写入临时文件并在完成后校验大小与摘要，通过后原子替换目标文件。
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
    ): Long =
        withContext(Dispatchers.IO) {
            val dir = File(cacheRootDir, "downloads")
            dir.mkdirs()
            val target = File(dir, fileName)
            val temp = File(dir, fileName + ".part")
            val request = Request.Builder().url(url).build()
            val call = sharedClient.newCall(request)
            val job = currentCoroutineContext()[Job]
            val handle = job?.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("HTTP " + response.code + " for " + url)
                    }
                    val body = response.body
                    val expectedSize = if (fileSize > 0) fileSize else body.contentLength()
                    FileOutputStream(temp).use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    if (!DigestVerifier.verifySize(temp, expectedSize)) {
                        throw IllegalStateException("下载文件大小不符: 期望 " + expectedSize + "，实际 " + temp.length())
                    }
                    if (!DigestVerifier.verifyDigest(temp, digest)) {
                        throw IllegalStateException("下载文件摘要校验失败")
                    }
                    if (target.exists()) target.delete()
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                        temp.delete()
                    }
                }
            } catch (e: CancellationException) {
                temp.delete()
                throw e
            } catch (e: Exception) {
                temp.delete()
                throw e
            } finally {
                handle?.dispose()
            }
            0L
        }

    private companion object {
        val sharedClient: OkHttpClient by lazy { OkHttpClient() }
    }
}