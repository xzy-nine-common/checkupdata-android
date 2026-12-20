package github.xzynine.checkupdata.internal

/** HTTP 响应；非 2xx 也作为正常响应返回，由调用方映射为结构化错误。 */
data class HttpResult(
    val statusCode: Int,
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
) {
    val isSuccessful: Boolean
        get() = statusCode in 200..299

    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/** HTTP 传输失败；由平台实现抛出，检查内核映射为结构化错误。 */
class HttpTransportException(
    val kind: Kind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Kind {
        NETWORK,
        TIMEOUT,
    }
}

/** 平台 HTTP 传输接口；实现必须复用连接并响应协程取消。 */
fun interface HttpTransport {
    suspend fun get(
        url: String,
        headers: Map<String, String>,
        connectTimeoutMs: Long,
        readTimeoutMs: Long,
    ): HttpResult
}
