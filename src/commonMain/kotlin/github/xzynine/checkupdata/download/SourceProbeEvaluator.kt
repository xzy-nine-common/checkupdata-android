package github.xzynine.checkupdata.download

import github.xzynine.checkupdata.internal.ProbeResponse

/** 把平台探测响应判定为候选源是否可用。 */
internal object SourceProbeEvaluator {
    fun evaluate(
        source: DownloadSource,
        expectedSize: Long,
        fileName: String,
        response: ProbeResponse,
        latencyMs: Long,
    ): SourceProbeResult {
        val status = response.statusCode
        if (status != 200 && status != 206) {
            return unavailable(source, status, latencyMs, "HTTP " + status)
        }
        if (response.bytesRead <= 0) {
            return unavailable(source, status, latencyMs, "响应为空")
        }
        val declaredTotal = response.declaredTotalSize
        if (expectedSize > 0 && declaredTotal != null && declaredTotal != expectedSize) {
            return unavailable(source, status, latencyMs, "大小不一致（期望 " + expectedSize + "，实际 " + declaredTotal + "）")
        }
        if (isZipPackage(fileName)) {
            val bytes = response.firstBytes
            val zip = bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
            if (!zip) return unavailable(source, status, latencyMs, "响应不是安装包")
        }
        return SourceProbeResult(source = source, available = true, statusCode = status, latencyMs = latencyMs)
    }

    fun unavailable(
        source: DownloadSource,
        statusCode: Int? = null,
        latencyMs: Long? = null,
        detail: String,
    ): SourceProbeResult =
        SourceProbeResult(
            source = source,
            available = false,
            statusCode = statusCode,
            latencyMs = latencyMs,
            detail = detail,
        )

    private fun isZipPackage(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return lower.endsWith(".apk") || lower.endsWith(".msix")
    }
}
