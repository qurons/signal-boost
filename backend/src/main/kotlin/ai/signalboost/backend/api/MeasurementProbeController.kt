package ai.signalboost.backend.api

import ai.signalboost.backend.shared.ApiException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Controlled measurement probe endpoints consumed by `mobile/measurement`'s
 * `JvmHttpProbeTransport` (SignalDoc/11_MEASUREMENT_METHODOLOGY.md).
 *
 * Security / DoS controls:
 *  - Download stream is strictly bounded to [MAX_DOWNLOAD_BYTES] (10 MB) and uses a constant O(1) zero buffer.
 *  - Upload sink discards incoming bytes in O(1) memory and caps consumption at [MAX_UPLOAD_BYTES] (5 MB).
 *  - All probe responses disable HTTP caching (`Cache-Control: no-store`).
 */
@RestController
@RequestMapping("/probe")
class MeasurementProbeController {

    companion object {
        const val MAX_DOWNLOAD_BYTES: Long = 10L * 1024L * 1024L
        const val MAX_UPLOAD_BYTES: Long = 5L * 1024L * 1024L
        const val DEFAULT_DOWNLOAD_BYTES: Long = 64L * 1024L
        private const val CHUNK_SIZE_BYTES: Int = 16 * 1024
        private val ZERO_CHUNK: ByteArray = ByteArray(CHUNK_SIZE_BYTES)
    }

    @GetMapping("/health")
    fun health(): ResponseEntity<Map<String, String>> =
        ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(
                mapOf(
                    "status" to "UP",
                    "protocol" to "HTTPS"
                )
            )

    @RequestMapping(value = ["/rtt"], method = [RequestMethod.GET, RequestMethod.HEAD])
    fun rtt(): ResponseEntity<String> =
        ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .contentType(MediaType.TEXT_PLAIN)
            .body("pong")

    @GetMapping("/download")
    fun download(
        @RequestParam(name = "bytes", defaultValue = "65536") bytes: Long,
        response: HttpServletResponse
    ) {
        if (bytes < 0L) {
            throw ApiException(
                status = HttpStatus.BAD_REQUEST,
                code = "INVALID_PROBE_SIZE",
                messageKey = "error.probe.invalid_size"
            )
        }

        val boundedBytes = bytes.coerceAtMost(MAX_DOWNLOAD_BYTES)
        response.status = HttpStatus.OK.value()
        response.contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        response.setContentLengthLong(boundedBytes)

        val out = response.outputStream
        var remaining = boundedBytes
        while (remaining > 0L) {
            val toWrite = minOf(remaining, ZERO_CHUNK.size.toLong()).toInt()
            out.write(ZERO_CHUNK, 0, toWrite)
            remaining -= toWrite
        }
        out.flush()
    }

    @PostMapping("/upload")
    fun upload(request: HttpServletRequest): ResponseEntity<Map<String, Long>> {
        val buffer = ByteArray(CHUNK_SIZE_BYTES)
        var bytesReceived = 0L

        request.inputStream.use { input ->
            while (bytesReceived < MAX_UPLOAD_BYTES) {
                val maxToRead = minOf(buffer.size.toLong(), MAX_UPLOAD_BYTES - bytesReceived).toInt()
                val read = input.read(buffer, 0, maxToRead)
                if (read == -1) break
                bytesReceived += read
            }
        }

        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(mapOf("bytesReceived" to bytesReceived))
    }
}
