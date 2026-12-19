package ai.signalboost.backend.shared

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Sliding-window per-client-IP rate limiter protecting `/api/v1/sessions`
 * and `/api/v1/sessions/{id}/explanation` from abuse and cost spikes.
 *
 * Returns HTTP 429 with the canonical [ErrorEnvelopeDto] (`RATE_LIMIT_EXCEEDED`)
 * and `X-Correlation-Id` without logging raw client IP addresses.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class RateLimitFilter(
    private val enabled: Boolean = true,
    private val maxRequestsPerMinute: Int = DEFAULT_MAX_REQUESTS_PER_MINUTE,
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) : OncePerRequestFilter() {

    @Autowired
    constructor(
        @Value("\${signalboost.rate-limit.enabled:true}") enabled: Boolean,
        @Value("\${signalboost.rate-limit.max-requests-per-minute:120}") maxRequestsPerMinute: Int
    ) : this(
        enabled = enabled,
        maxRequestsPerMinute = maxRequestsPerMinute,
        clockMillis = { System.currentTimeMillis() }
    )

    companion object {
        const val DEFAULT_MAX_REQUESTS_PER_MINUTE: Int = 120
        const val WINDOW_MS: Long = 60_000L
        private const val MAX_TRACKED_CLIENTS: Int = 10_000
        private val EXPLANATION_PATH_REGEX = Regex("^/api/v1/sessions/[^/]+/explanation/?$")
    }

    private val log = LoggerFactory.getLogger(RateLimitFilter::class.java)
    private val json = Json { encodeDefaults = true }
    private val buckets = ConcurrentHashMap<String, ArrayDeque<Long>>()

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        if (!enabled || maxRequestsPerMinute <= 0 || !isRateLimitedPath(request.requestURI)) {
            filterChain.doFilter(request, response)
            return
        }

        val now = clockMillis()
        val clientKey = extractClientKey(request)
        val retryAfterSeconds = tryConsume(clientKey, now)

        if (retryAfterSeconds != null) {
            val correlationId = resolveCorrelationId(request)
            response.status = HttpStatus.TOO_MANY_REQUESTS.value()
            response.contentType = "${MediaType.APPLICATION_JSON_VALUE};charset=UTF-8"
            response.setHeader(CORRELATION_ID_HEADER, correlationId)
            response.setHeader(HttpHeaders.RETRY_AFTER, retryAfterSeconds.toString())

            val envelope = ErrorEnvelopeDto(
                error = ErrorBodyDto(
                    code = "RATE_LIMIT_EXCEEDED",
                    messageKey = "error.rate_limit.exceeded",
                    correlationId = correlationId,
                    retryable = true,
                    details = emptyList()
                )
            )
            // Log safely without raw client IP or PII
            log.warn(
                "event=api.rate_limit_exceeded correlation_id={} path_group={}",
                correlationId,
                classifyPathGroup(request.requestURI)
            )
            response.writer.write(json.encodeToString(envelope))
            response.writer.flush()
            return
        }

        filterChain.doFilter(request, response)
    }

    fun reset() {
        buckets.clear()
    }

    internal fun isRateLimitedPath(requestUri: String?): Boolean {
        if (requestUri.isNullOrBlank()) return false
        val normalized = requestUri.substringBefore('?')
        return normalized == "/api/v1/sessions" ||
            normalized == "/api/v1/sessions/" ||
            EXPLANATION_PATH_REGEX.matches(normalized)
    }

    private fun classifyPathGroup(requestUri: String?): String =
        if (requestUri != null && EXPLANATION_PATH_REGEX.matches(requestUri.substringBefore('?'))) {
            "sessions.explanation"
        } else {
            "sessions"
        }

    private fun extractClientKey(request: HttpServletRequest): String {
        val forwarded = request.getHeader("X-Forwarded-For")
            ?.split(',')
            ?.firstOrNull()
            ?.trim()
        return if (!forwarded.isNullOrBlank()) {
            forwarded
        } else {
            request.remoteAddr?.takeIf { it.isNotBlank() } ?: "unknown"
        }
    }

    private fun resolveCorrelationId(request: HttpServletRequest): String {
        MDC.get("correlation_id")?.takeIf { it.isNotBlank() }?.let { return it }
        val header = request.getHeader(CORRELATION_ID_HEADER)
        return if (!header.isNullOrBlank() && header.length <= 64) {
            header
        } else {
            UUID.randomUUID().toString()
        }
    }

    /**
     * Returns `null` if the request is allowed, or the number of seconds until
     * the oldest request in the sliding window expires if the limit is exceeded.
     */
    private fun tryConsume(clientKey: String, nowMs: Long): Long? {
        if (buckets.size > MAX_TRACKED_CLIENTS) {
            pruneExpiredBuckets(nowMs)
        }
        val window = buckets.computeIfAbsent(clientKey) { ArrayDeque() }
        synchronized(window) {
            val cutoff = nowMs - WINDOW_MS
            while (window.isNotEmpty() && window.first() <= cutoff) {
                window.removeFirst()
            }
            if (window.size >= maxRequestsPerMinute) {
                val oldest = window.first()
                return (((oldest + WINDOW_MS) - nowMs + 999L) / 1000L).coerceIn(1L, 60L)
            }
            window.addLast(nowMs)
            return null
        }
    }

    private fun pruneExpiredBuckets(nowMs: Long) {
        val cutoff = nowMs - WINDOW_MS
        buckets.entries.removeIf { (_, window) ->
            synchronized(window) {
                while (window.isNotEmpty() && window.first() <= cutoff) {
                    window.removeFirst()
                }
                window.isEmpty()
            }
        }
    }
}
