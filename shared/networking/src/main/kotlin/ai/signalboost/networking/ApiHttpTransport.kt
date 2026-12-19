package ai.signalboost.networking

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID

/**
 * Canonical HTTP request/response primitives for shared networking (zero Android framework imports).
 */
data class ApiHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null
) {
    /**
     * Redacts Authorization header values so tokens are never exposed in logs or diagnostics.
     */
    override fun toString(): String {
        val redactedHeaders = headers.mapValues { (key, value) ->
            if (key.equals("Authorization", ignoreCase = true)) "[REDACTED_TOKEN]" else value
        }
        return "ApiHttpRequest(method=$method, url=$url, headers=$redactedHeaders, hasBody=${body != null})"
    }
}

data class ApiHttpResponse(
    val statusCode: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap()
) {
    val isSuccessful: Boolean
        get() = statusCode in 200..299
}

interface ApiHttpTransport {
    suspend fun execute(request: ApiHttpRequest): ApiHttpResponse
}

/**
 * Pure JVM/Android-compatible HTTP transport backed by [HttpURLConnection].
 *
 * Applies standard JSON headers (`Accept`, `Content-Type`, `X-Correlation-Id`) and forwards
 * caller-provided headers such as `Idempotency-Key` and `Authorization` without logging tokens.
 */
class HttpUrlConnectionApiTransport(
    private val connectTimeoutMs: Int = 5000,
    private val readTimeoutMs: Int = 10000
) : ApiHttpTransport {

    override suspend fun execute(request: ApiHttpRequest): ApiHttpResponse = withContext(Dispatchers.IO) {
        val url = URI.create(request.url).toURL()
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = request.method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            useCaches = false
            instanceFollowRedirects = false
            doInput = true
        }

        try {
            val existingHeaderKeys = request.headers.keys.map { it.lowercase() }.toSet()

            if ("accept" !in existingHeaderKeys) {
                connection.setRequestProperty("Accept", "application/json")
            }
            if (request.body != null && "content-type" !in existingHeaderKeys) {
                connection.setRequestProperty("Content-Type", "application/json")
            }
            if ("x-correlation-id" !in existingHeaderKeys) {
                connection.setRequestProperty("X-Correlation-Id", UUID.randomUUID().toString())
            }

            request.headers.forEach { (key, value) ->
                connection.setRequestProperty(key, value)
            }

            if (request.body != null) {
                connection.doOutput = true
                val bytes = request.body.toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { output ->
                    output.write(bytes)
                    output.flush()
                }
            }

            val statusCode = connection.responseCode
            val responseStream = if (statusCode in 200..399) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val responseBody = responseStream
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
                ?: ""

            val responseHeaders = linkedMapOf<String, String>()
            connection.headerFields.forEach { (key, values) ->
                if (key != null && !values.isNullOrEmpty()) {
                    responseHeaders[key] = values.joinToString(",")
                }
            }

            ApiHttpResponse(
                statusCode = statusCode,
                body = responseBody,
                headers = responseHeaders
            )
        } finally {
            connection.disconnect()
        }
    }
}
