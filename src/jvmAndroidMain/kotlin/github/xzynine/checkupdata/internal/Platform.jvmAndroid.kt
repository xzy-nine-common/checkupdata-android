package github.xzynine.checkupdata.internal

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal val jvmIoDispatcher: CoroutineDispatcher = Dispatchers.IO

internal fun jvmNowMillis(): Long = System.currentTimeMillis()

internal fun jvmFormatDateTime(epochMillis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(epochMillis))

internal fun jvmReadTextFile(path: String): String? =
    try {
        val file = File(path)
        if (!file.exists()) null else file.readText()
    } catch (e: Exception) {
        null
    }

internal fun jvmWriteTextFile(
    path: String,
    text: String,
): Boolean =
    try {
        val file = File(path)
        file.parentFile?.mkdirs()
        file.writeText(text)
        true
    } catch (e: Exception) {
        false
    }

internal fun jvmDeleteFileIfExists(path: String): Boolean =
    try {
        val file = File(path)
        !file.exists() || file.delete()
    } catch (e: Exception) {
        false
    }

internal fun jvmMakeDirectories(path: String): Boolean =
    try {
        val dir = File(path)
        if (dir.exists()) dir.isDirectory else dir.mkdirs()
    } catch (e: Exception) {
        false
    }

internal fun jvmJoinPath(
    parent: String,
    child: String,
): String = File(parent, child).path

/** OkHttp 传输：复用单一客户端，按调用取消，网络异常映射为 [HttpTransportException]。 */
class OkHttpTransport(
    private val client: OkHttpClient = sharedClient(),
) : HttpTransport {
    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        connectTimeoutMs: Long,
        readTimeoutMs: Long,
    ): HttpResult {
        val builder =
            Request.Builder().url(url)
            headers.forEach { (name, value) -> builder.header(name, value) }
        val call =
            client.newBuilder()
                .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                .build()
                .newCall(builder.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) {
                        if (continuation.isCancelled) return
                        val kind =
                            if (e is SocketTimeoutException || e.message?.contains("timeout", ignoreCase = true) == true) {
                                HttpTransportException.Kind.TIMEOUT
                            } else {
                                HttpTransportException.Kind.NETWORK
                            }
                        continuation.resumeWithException(HttpTransportException(kind, e.message ?: "network error", e))
                    }

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        response.use {
                            val body = it.body.string()
                            val result = HttpResult(it.code, it.headers.toMultimap().mapValues { entry -> entry.value.joinToString(",") }, body)
                            if (continuation.isActive) continuation.resume(result)
                        }
                    }
                },
            )
        }
    }

    private companion object {
        fun sharedClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
    }
}