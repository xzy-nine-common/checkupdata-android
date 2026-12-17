package github.xzynine.checkupdata.internal

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

internal val jvmIoDispatcher: CoroutineDispatcher = Dispatchers.IO

internal fun jvmNowMillis(): Long = System.currentTimeMillis()

internal fun jvmFormatDateTime(epochMillis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(epochMillis))

internal suspend fun jvmHttpGetText(
    url: String,
    headers: Map<String, String>,
    connectTimeoutMs: Long,
    readTimeoutMs: Long,
): String? {
    val client =
        OkHttpClient.Builder()
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .build()
    val builder = Request.Builder().url(url)
    headers.forEach { (name, value) -> builder.header(name, value) }
    val request = builder.build()
    return try {
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body.string() else null
        }
    } catch (e: Exception) {
        null
    }
}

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