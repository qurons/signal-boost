package ai.signalboost.consent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Privacy violation categories enforced before any outbound telemetry or crowd upload
 * (`FR-CROWD-001`, `FR-CROWD-002`, `SignalDoc/12_CROWD_GEO_INTELLIGENCE.md` Sec 3 & 11,
 * `docs/adr/ADR-005-crowd-upload-opt-in.md`).
 */
@Serializable
enum class PrivacyViolationCode {
    CROWD_CONSENT_NOT_GRANTED,
    FORBIDDEN_LOCATION_FIELD,
    FORBIDDEN_ROUTE_FIELD,
    FORBIDDEN_HARDWARE_ID_FIELD,
    EXACT_COORDINATES_IN_VALUE,
    OVERLY_FINE_SPATIAL_BUCKET,
    INVALID_PAYLOAD_JSON
}

@Serializable
data class PrivacyViolation(
    val code: PrivacyViolationCode,
    val fieldPath: String,
    val detail: String
)

@Serializable
data class PayloadPrivacyInspectionResult(
    val allowed: Boolean,
    val violations: List<PrivacyViolation>
)

/**
 * Outbound payload inspection security guard for `FR-CROWD-002` ("Exact location not uploaded by default").
 *
 * Guarantees that:
 * 1. Exact GPS coordinates, altitude/accuracy, continuous routes, and stable hardware identifiers
 *    cannot appear in outbound session/measurement/crowd JSON payloads.
 * 2. Exact coordinate literals cannot be smuggled inside arbitrary string values.
 * 3. Any `coarseCellId` field uses only an approved coarse spatial bucket format.
 * 4. Crowd uploads require explicit `CROWD_TELEMETRY` consent (`FR-CROWD-001`).
 */
object LocationPrivacyGuard {

    private val FORBIDDEN_LOCATION_KEYS: Set<String> = setOf(
        "latitude",
        "longitude",
        "lat",
        "lng",
        "lon",
        "gps",
        "gpslat",
        "gpslon",
        "gpscoordinates",
        "exactlocation",
        "preciselocation",
        "coordinates",
        "coords",
        "altitude",
        "accuracymeters",
        "locationaccuracy",
        "bearing",
        "speedmps",
        "geopoint"
    )

    private val FORBIDDEN_ROUTE_KEYS: Set<String> = setOf(
        "route",
        "track",
        "waypoints",
        "polyline",
        "breadcrumb",
        "breadcrumbs",
        "locationhistory",
        "gpshistory"
    )

    private val FORBIDDEN_HARDWARE_ID_KEYS: Set<String> = setOf(
        "imei",
        "imsi",
        "iccid",
        "macaddress",
        "bssid",
        "androidid",
        "serialnumber",
        "devicefingerprint",
        "advertisingid",
        "idfa",
        "idfv"
    )

    private val GEO_URI_REGEX = Regex(
        """(?i)\bgeo:\s*[-+]?(?:[1-8]?\d(?:\.\d+)?|90(?:\.0+)?)\s*,\s*[-+]?(?:1[0-7]\d(?:\.\d+)?|[1-9]?\d(?:\.\d+)?|180(?:\.0+)?)"""
    )

    // Matches decimal-degree coordinate pairs with >= 3 fractional digits (<= ~110 m precision)
    private val EXACT_COORD_PAIR_REGEX = Regex(
        """(?<![A-Za-z0-9_.-])[-+]?(?:[1-8]?\d\.\d{3,}|90\.0{3,})\s*[,;/]\s*[-+]?(?:1[0-7]\d\.\d{3,}|[1-9]?\d\.\d{3,}|180\.0{3,})(?![A-Za-z0-9_.-])"""
    )

    // Approved coarse spatial bucket formats (no raw GPS, no geohash precision > 5 chars)
    private val COARSE_BUCKET_REGEX = Regex(
        """^(?:h3-[a-z0-9][a-z0-9-]{1,39}|grid-[a-z0-9][a-z0-9-]{1,39}|region-[a-z0-9][a-z0-9-]{1,39}|cell-[a-z0-9][a-z0-9-]{1,39}|geohash-[0-9b-hjkmnp-z]{3,5})$""",
        RegexOption.IGNORE_CASE
    )

    fun containsExactCoordinates(value: String): Boolean {
        return GEO_URI_REGEX.containsMatchIn(value) || EXACT_COORD_PAIR_REGEX.containsMatchIn(value)
    }

    fun isValidCoarseCellId(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || containsExactCoordinates(trimmed)) {
            return false
        }
        return COARSE_BUCKET_REGEX.matches(trimmed)
    }

    fun inspectOutboundPayload(
        payloadJson: String,
        consentState: ConsentStateMachine? = null,
        isCrowdUpload: Boolean = false
    ): PayloadPrivacyInspectionResult {
        val violations = mutableListOf<PrivacyViolation>()

        if (isCrowdUpload && consentState != null && !consentState.isGranted(ConsentPurpose.CROWD_TELEMETRY)) {
            violations += PrivacyViolation(
                code = PrivacyViolationCode.CROWD_CONSENT_NOT_GRANTED,
                fieldPath = "$",
                detail = "CROWD_TELEMETRY consent is default OFF and has not been explicitly granted (FR-CROWD-001)."
            )
        }

        val root = try {
            Json.parseToJsonElement(payloadJson)
        } catch (e: Exception) {
            violations += PrivacyViolation(
                code = PrivacyViolationCode.INVALID_PAYLOAD_JSON,
                fieldPath = "$",
                detail = "Payload could not be parsed as JSON: ${e.message}"
            )
            return PayloadPrivacyInspectionResult(allowed = false, violations = violations)
        }

        walkElement(root, "$", violations)
        return PayloadPrivacyInspectionResult(
            allowed = violations.isEmpty(),
            violations = violations
        )
    }

    private fun walkElement(
        element: JsonElement,
        path: String,
        violations: MutableList<PrivacyViolation>
    ) {
        when (element) {
            is JsonObject -> {
                for ((rawKey, value) in element) {
                    val childPath = "$path.$rawKey"
                    val normalizedKey = normalizeKey(rawKey)

                    when {
                        normalizedKey in FORBIDDEN_LOCATION_KEYS -> {
                            violations += PrivacyViolation(
                                code = PrivacyViolationCode.FORBIDDEN_LOCATION_FIELD,
                                fieldPath = childPath,
                                detail = "Exact location field '$rawKey' is forbidden in outbound payloads (FR-CROWD-002)."
                            )
                        }
                        normalizedKey in FORBIDDEN_ROUTE_KEYS -> {
                            violations += PrivacyViolation(
                                code = PrivacyViolationCode.FORBIDDEN_ROUTE_FIELD,
                                fieldPath = childPath,
                                detail = "Route/track field '$rawKey' is forbidden in outbound payloads (FR-CROWD-002)."
                            )
                        }
                        normalizedKey in FORBIDDEN_HARDWARE_ID_KEYS -> {
                            violations += PrivacyViolation(
                                code = PrivacyViolationCode.FORBIDDEN_HARDWARE_ID_FIELD,
                                fieldPath = childPath,
                                detail = "Stable hardware identifier field '$rawKey' is forbidden in outbound payloads."
                            )
                        }
                        normalizedKey == "coarsecellid" && value is JsonPrimitive && value.isString -> {
                            if (!isValidCoarseCellId(value.content)) {
                                violations += PrivacyViolation(
                                    code = PrivacyViolationCode.OVERLY_FINE_SPATIAL_BUCKET,
                                    fieldPath = childPath,
                                    detail = "Spatial bucket '${value.content}' is not an approved coarse cell format (FR-CROWD-002)."
                                )
                            }
                        }
                    }

                    walkElement(value, childPath, violations)
                }
            }
            is JsonArray -> {
                element.forEachIndexed { index, item ->
                    walkElement(item, "$path[$index]", violations)
                }
            }
            is JsonPrimitive -> {
                if (element.isString && containsExactCoordinates(element.content)) {
                    violations += PrivacyViolation(
                        code = PrivacyViolationCode.EXACT_COORDINATES_IN_VALUE,
                        fieldPath = path,
                        detail = "String value appears to contain exact GPS coordinates (FR-CROWD-002)."
                    )
                }
            }
        }
    }

    private fun normalizeKey(key: String): String {
        return key.lowercase().replace("_", "").replace("-", "")
    }
}
