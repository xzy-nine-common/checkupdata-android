package github.xzynine.checkupdata.internal

import kotlinx.coroutines.CoroutineDispatcher

// Android 与 JVM 都是 JVM 平台，actual 声明放在两者共享的中间源集。
internal actual val ioDispatcher: CoroutineDispatcher = jvmIoDispatcher

internal actual fun nowMillis(): Long = jvmNowMillis()

internal actual fun formatDateTime(epochMillis: Long): String = jvmFormatDateTime(epochMillis)

internal actual fun readTextFile(path: String): String? = jvmReadTextFile(path)

internal actual fun writeTextFile(
    path: String,
    text: String,
): Boolean = jvmWriteTextFile(path, text)

internal actual fun deleteFileIfExists(path: String): Boolean = jvmDeleteFileIfExists(path)

internal actual fun makeDirectories(path: String): Boolean = jvmMakeDirectories(path)

internal actual fun joinPath(
    parent: String,
    child: String,
): String = jvmJoinPath(parent, child)

private val sharedTransport: HttpTransport by lazy { OkHttpTransport() }

internal actual fun okHttpTransport(): HttpTransport = sharedTransport

private val sharedProbe: DownloadProbe by lazy { OkHttpDownloadProbe() }

internal actual fun okHttpProbe(): DownloadProbe = sharedProbe
