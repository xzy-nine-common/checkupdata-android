package github.xzynine.checkupdata.download

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * 下载文件校验：宽松放行策略。
 *
 * 声明大小大于 0 时必须一致；合法 `sha256:<64位十六进制>` 摘要必须匹配；
 * 摘要缺失、格式不符或算法不支持时跳过摘要并标记未校验。
 */
object DigestVerifier {
    /** 校验结果；[valid] 为 false 时 [detail] 说明失败原因。 */
    data class CheckResult(
        val valid: Boolean,
        val sizeVerified: Boolean = false,
        val digestVerified: Boolean = false,
        val detail: String? = null,
    )

    /** 文件内容检查：实际字节数与 SHA-256 十六进制值。 */
    data class Inspection(
        val size: Long,
        val sha256Hex: String,
    )

    /** 解析合法的 `sha256:<64位十六进制>` 摘要；不符合格式或算法不支持时返回 null。 */
    fun parseSha256(expectedDigest: String?): String? {
        val digest = expectedDigest?.trim().orEmpty()
        val colon = digest.indexOf(':')
        if (colon <= 0) return null
        val algorithm = digest.substring(0, colon).trim().lowercase()
        if (algorithm != "sha256") return null
        val hex = digest.substring(colon + 1).trim().lowercase()
        if (hex.length != 64 || hex.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        return hex
    }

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
     * 摘要为空、格式不符或不是 sha256 时跳过并返回 true。
     */
    fun verifyDigest(
        file: File,
        expectedDigest: String?,
    ): Boolean {
        val expected = parseSha256(expectedDigest) ?: return true
        return sha256Hex(file) == expected
    }

    /** 按宽松策略校验文件；只在需要比对合法摘要时计算 SHA-256。 */
    fun check(
        file: File,
        expectedSize: Long,
        expectedDigest: String?,
    ): CheckResult {
        val actualSize = file.length()
        val sizeVerified = expectedSize > 0
        if (sizeVerified && actualSize != expectedSize) {
            return CheckResult(valid = false, sizeVerified = true, detail = "下载文件大小不符: 期望 " + expectedSize + "，实际 " + actualSize)
        }
        val expected = parseSha256(expectedDigest)
        if (expected == null) {
            return CheckResult(valid = true, sizeVerified = sizeVerified, digestVerified = false)
        }
        val actual = sha256Hex(file)
        if (actual != expected) {
            return CheckResult(valid = false, sizeVerified = sizeVerified, digestVerified = false, detail = "下载文件摘要校验失败")
        }
        return CheckResult(valid = true, sizeVerified = sizeVerified, digestVerified = true)
    }

    /** 按宽松策略校验已读取的字节流检查结果。 */
    fun check(
        inspection: Inspection,
        expectedSize: Long,
        expectedDigest: String?,
    ): CheckResult {
        val sizeVerified = expectedSize > 0
        if (sizeVerified && inspection.size != expectedSize) {
            return CheckResult(valid = false, sizeVerified = true, detail = "下载文件大小不符: 期望 " + expectedSize + "，实际 " + inspection.size)
        }
        val expected = parseSha256(expectedDigest)
        if (expected == null) {
            return CheckResult(valid = true, sizeVerified = sizeVerified, digestVerified = false)
        }
        if (inspection.sha256Hex != expected) {
            return CheckResult(valid = false, sizeVerified = sizeVerified, digestVerified = false, detail = "下载文件摘要校验失败")
        }
        return CheckResult(valid = true, sizeVerified = sizeVerified, digestVerified = true)
    }

    /** 读取字节流计算大小与 SHA-256；调用方负责关闭流。 */
    fun inspect(input: InputStream): Inspection {
        val md = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            md.update(buffer, 0, read)
            total += read
        }
        return Inspection(total, md.digest().joinToString("") { byte -> "%02x".format(byte) })
    }

    fun sha256Hex(file: File): String =
        file.inputStream().use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                md.update(buffer, 0, read)
            }
            md.digest().joinToString("") { byte -> "%02x".format(byte) }
        }
}
