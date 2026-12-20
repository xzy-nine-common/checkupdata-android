package github.xzynine.checkupdata.internal

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * OkHttp 下载源探测：用带 Range 的 GET 读取安装包开头片段。
 *
 * 返回 200 或 206 且读到字节即视为协议可下载；不整包读取，响应体为二进制安全读取。
 */
internal class OkHttpDownloadProbe(
    private val client: OkHttpClient = sharedClient(),
) : DownloadProbe {
    override suspend fun probe(
        url: String,
        maxBytes: Int,
        connectTimeoutMs: Long,
        readTimeoutMs: Long,
    ): ProbeResponse {
        val request =
            Request.Builder()
                .url(url)
                .header("Range", "bytes=0-" + (maxBytes - 1))
                .header("Accept-Encoding", "identity")
                .build()
        val call =
            client.newBuilder()
                .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                .build()
                .newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        try {
                            response.use { result ->
                                val bytes = readPrefix(result, maxBytes)
                                val declaredTotal = declaredTotalSize(result)
                                if (continuation.isActive) {
                                    continuation.resume(
                                        ProbeResponse(
                                            statusCode = result.code,
                                            bytesRead = bytes.size,
                                            declaredTotalSize = declaredTotal,
                                            firstBytes = bytes,
                                            finalUrl = result.request.url.toString(),
                                        ),
                                    )
                                }
                            }
                        } catch (e: IOException) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }
                    }
                },
            )
        }
    }

    private fun readPrefix(
        response: Response,
        maxBytes: Int,
    ): ByteArray {
        val body = response.body
        val buffer = ByteArray(minOf(maxBytes, 8192))
        var total = 0
        val output = java.io.ByteArrayOutputStream(minOf(maxBytes, 8192))
        body.byteStream().use { input ->
            while (total < maxBytes) {
                val want = minOf(buffer.size, maxBytes - total)
                val read = input.read(buffer, 0, want)
                if (read < 0) break
                output.write(buffer, 0, read)
                total += read
            }
        }
        return output.toByteArray()
    }

    private fun declaredTotalSize(response: Response): Long? {
        if (response.code == 206) {
            val contentRange = response.header("Content-Range") ?: return null
            val totalPart = contentRange.substringAfterLast('/', "*").trim()
            return totalPart.toLongOrNull()
        }
        val length = response.header("Content-Length")?.trim()?.toLongOrNull()
        return length?.takeIf { it >= 0 }
    }

    private companion object {
        fun sharedClient(): OkHttpClient =
            OkHttpClient.Builder()
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
    }
}
