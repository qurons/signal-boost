package ai.signalboost.backend.shared

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.filter.OncePerRequestFilter
import java.time.Instant
import java.util.UUID

/**
 * Shared cross-cutting controls:
 *  - Correlation ID header & MDC propagation (NFR-OBS-001)
 *  - Safe ErrorEnvelope without stack traces or internal secrets (09_API_CONTRACT.md Sec 9)
 *  - Structured PII-free event logger (16_DEVOPS_OBSERVABILITY.md Sec 4-5)
 */

const val CORRELATION_ID_HEADER = "X-Correlation-Id"
const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"

@Serializable
data class ErrorDetailDto(val field: String, val reason: String)

@Serializable
data class ErrorBodyDto(
    val code: String,
    val messageKey: String,
    val correlationId: String,
    val retryable: Boolean,
    val details: List<ErrorDetailDto> = emptyList()
)

@Serializable
data class ErrorEnvelopeDto(val error: ErrorBodyDto)

class ApiException(
    val status: HttpStatus,
    val code: String,
    val messageKey: String,
    val retryable: Boolean = false,
    val details: List<ErrorDetailDto> = emptyList()
) : RuntimeException(code)

object CorrelationContext {
    fun current(): String = MDC.get("correlation_id") ?: UUID.randomUUID().toString()
}

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class CorrelationIdFilter : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val incoming = request.getHeader(CORRELATION_ID_HEADER)
        val correlationId = if (!incoming.isNullOrBlank() && incoming.length <= 64) {
            incoming
        } else {
            UUID.randomUUID().toString()
        }
        MDC.put("correlation_id", correlationId)
        response.setHeader(CORRELATION_ID_HEADER, correlationId)
        try {
            filterChain.doFilter(request, response)
        } finally {
            MDC.remove("correlation_id")
        }
    }
}

@RestControllerAdvice
class GlobalExceptionHandler {
    private val log = LoggerFactory.getLogger(GlobalExceptionHandler::class.java)

    @ExceptionHandler(ApiException::class)
    fun handleApiException(ex: ApiException): ResponseEntity<ErrorEnvelopeDto> {
        val corrId = CorrelationContext.current()
        return ResponseEntity
            .status(ex.status)
            .header(CORRELATION_ID_HEADER, corrId)
            .body(
                ErrorEnvelopeDto(
                    ErrorBodyDto(
                        code = ex.code,
                        messageKey = ex.messageKey,
                        correlationId = corrId,
                        retryable = ex.retryable,
                        details = ex.details
                    )
                )
            )
    }

    @ExceptionHandler(IllegalArgumentException::class)
    fun handleBadRequest(ex: IllegalArgumentException): ResponseEntity<ErrorEnvelopeDto> {
        val corrId = CorrelationContext.current()
        return ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .header(CORRELATION_ID_HEADER, corrId)
            .body(
                ErrorEnvelopeDto(
                    ErrorBodyDto(
                        code = "VALIDATION_ERROR",
                        messageKey = "error.validation.invalid",
                        correlationId = corrId,
                        retryable = false,
                        details = listOf(ErrorDetailDto("request", ex.message ?: "Invalid request"))
                    )
                )
            )
    }

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(ex: Exception): ResponseEntity<ErrorEnvelopeDto> {
        val corrId = CorrelationContext.current()
        // Log safely without exposing stack trace or secrets to clients
        log.error("event=api.unexpected_error correlation_id={} exception_type={}", corrId, ex.javaClass.simpleName)
        return ResponseEntity
            .status(HttpStatus.INTERNAL_SERVER_ERROR)
            .header(CORRELATION_ID_HEADER, corrId)
            .body(
                ErrorEnvelopeDto(
                    ErrorBodyDto(
                        code = "INTERNAL_ERROR",
                        messageKey = "error.internal",
                        correlationId = corrId,
                        retryable = true
                    )
                )
            )
    }
}

@Component
class StructuredEventLogger {
    private val log = LoggerFactory.getLogger("signalboost.audit")

    fun info(service: String, eventName: String, fields: Map<String, Any?> = emptyMap()) {
        val payload = buildString {
            append("{\"timestamp\":\"").append(Instant.now()).append("\"")
            append(",\"severity\":\"INFO\"")
            append(",\"service\":\"").append(service).append("\"")
            append(",\"event.name\":\"").append(eventName).append("\"")
            append(",\"correlation_id\":\"").append(CorrelationContext.current()).append("\"")
            fields.forEach { (k, v) ->
                if (v != null) {
                    append(",\"").append(k).append("\":\"").append(v.toString().replace("\"", "'")).append("\"")
                }
            }
            append("}")
        }
        log.info(payload)
    }
}
