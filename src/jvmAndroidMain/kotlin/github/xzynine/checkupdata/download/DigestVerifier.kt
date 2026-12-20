package github.xzynine.checkupdata.download

import java.io.File
import java.security.MessageDigest

/** 下载文件校验：大小与 sha256 摘要。 */
object DigestVerifier {
    /** 校验文件大小；期望值不大于 0 时跳过。 */
    fun verifySize(
        file: File,
        expectedSize: Long,
    ): Boolean {
        if (expectedSize <= 0) return true
        return file.length() == expectedSize
    }

    /**
     * 校验 GitHub 资产 digest 字段（形如 `sha256:<hex>`）。
     *
     * 摘要为空或不是 sha256 格式时跳过并返回 true。
     */
    fun verifyDigest(
        file: File,
        expectedDigest: String?,
    ): Boolean {
        val digest = expectedDigest?.trim().orEmpty()
        if (digest.isEmpty()) return true
        val colon = digest.indexOf(':')
        if (colon <= 0) return true
        val algorithm = digest.substring(0, colon).lowercase()
        if (algorithm != "sha256") return true
        val expected = digest.substring(colon + 1).trim().lowercase()
        if (expected.isEmpty()) return true
        val actual = sha256Hex(file)
        return actual == expected
    }

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { byte -> "%02x".format(byte) }
    }
}