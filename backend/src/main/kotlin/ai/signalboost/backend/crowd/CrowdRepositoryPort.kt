package ai.signalboost.backend.crowd

import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.RadioTechnology
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Persistence port separating V2 raw consented crowd ingestion from privacy-safe
 * public crowd tiles (`SignalDoc/12_CROWD_GEO_INTELLIGENCE.md` Sec 8, `V2__crowd_aggregation_tables.sql`).
 */
interface CrowdRepositoryPort {
    fun saveContribution(contribution: CrowdContribution, consentPolicyVersion: String = "privacy-1.0.0")
    fun listContributions(): List<CrowdContribution>
    fun replacePublicTiles(tiles: List<PublicCrowdTile>)
    fun listPublicTiles(): List<PublicCrowdTile>
    fun clearAll()
}

@Repository
class InMemoryCrowdRepository : CrowdRepositoryPort {
    private val contributions = CopyOnWriteArrayList<CrowdContribution>()
    private val tiles = CopyOnWriteArrayList<PublicCrowdTile>()

    override fun saveContribution(contribution: CrowdContribution, consentPolicyVersion: String) {
        if (contributions.none { it.sessionId == contribution.sessionId }) {
            contributions.add(contribution)
        }
    }

    override fun listContributions(): List<CrowdContribution> = contributions.toList()

    override fun replacePublicTiles(tiles: List<PublicCrowdTile>) {
        this.tiles.clear()
        this.tiles.addAll(tiles)
    }

    override fun listPublicTiles(): List<PublicCrowdTile> = tiles.toList()

    override fun clearAll() {
        contributions.clear()
        tiles.clear()
    }
}

/**
 * JDBC implementation targeting `V2__crowd_aggregation_tables.sql` (PostgreSQL / H2 PostgreSQL mode).
 * Public read queries target `public_crowd_tile` exclusively, never `crowd_contribution_raw`.
 */
class JdbcCrowdRepository(
    private val jdbc: JdbcTemplate
) : CrowdRepositoryPort {

    override fun saveContribution(contribution: CrowdContribution, consentPolicyVersion: String) {
        val existingCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM crowd_contribution_raw WHERE session_id = ?",
            Int::class.java,
            contribution.sessionId
        ) ?: 0
        if (existingCount > 0) return

        jdbc.update(
            """
            INSERT INTO crowd_contribution_raw (
                contribution_id, session_id, contributor_bucket_hash, coarse_cell_id, time_bucket,
                transport, radio_technology, operator_code, device_family,
                download_bps, upload_bps, latency_ms, method_version,
                consent_granted, consent_policy_version
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            contribution.sessionId,
            contribution.contributorBucketHash,
            contribution.coarseCellId,
            contribution.timeBucket,
            contribution.transport.name,
            contribution.radioTechnology?.name,
            contribution.operatorCode,
            contribution.deviceFamily,
            contribution.downloadBps,
            contribution.uploadBps,
            contribution.latencyMs,
            contribution.methodVersion,
            contribution.consentGranted,
            consentPolicyVersion
        )
    }

    override fun listContributions(): List<CrowdContribution> {
        return jdbc.query(
            """
            SELECT session_id, contributor_bucket_hash, coarse_cell_id, time_bucket,
                   transport, radio_technology, operator_code, device_family,
                   download_bps, upload_bps, latency_ms, method_version, consent_granted
            FROM crowd_contribution_raw
            ORDER BY ingested_at ASC
            """.trimIndent()
        ) { rs, _ ->
            CrowdContribution(
                sessionId = rs.getString("session_id"),
                contributorBucketHash = rs.getString("contributor_bucket_hash"),
                coarseCellId = rs.getString("coarse_cell_id"),
                timeBucket = rs.getString("time_bucket"),
                transport = NetworkTransport.valueOf(rs.getString("transport")),
                radioTechnology = rs.getString("radio_technology")?.let { RadioTechnology.valueOf(it) },
                operatorCode = rs.getString("operator_code"),
                deviceFamily = rs.getString("device_family"),
                downloadBps = rs.getObject("download_bps")?.let { (it as Number).toLong() },
                uploadBps = rs.getObject("upload_bps")?.let { (it as Number).toLong() },
                latencyMs = rs.getObject("latency_ms")?.let { (it as Number).toDouble() },
                methodVersion = rs.getString("method_version"),
                consentGranted = rs.getBoolean("consent_granted")
            )
        }
    }

    override fun replacePublicTiles(tiles: List<PublicCrowdTile>) {
        jdbc.update("DELETE FROM public_crowd_tile")
        for (tile in tiles) {
            jdbc.update(
                """
                INSERT INTO public_crowd_tile (
                    tile_id, coarse_cell_id, time_bucket, transport, operator_code,
                    method_version, sample_count_band, median_download_mbps,
                    p25_download_mbps, p75_download_mbps, median_upload_mbps,
                    median_latency_ms, confidence_band
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                tile.coarseCellId,
                tile.timeBucket,
                tile.transport.name,
                tile.operatorCode,
                tile.methodVersion,
                tile.sampleCountBand,
                tile.medianDownloadMbps,
                tile.p25DownloadMbps,
                tile.p75DownloadMbps,
                tile.medianUploadMbps,
                tile.medianLatencyMs,
                tile.confidenceBand.name
            )
        }
    }

    override fun listPublicTiles(): List<PublicCrowdTile> {
        return jdbc.query(
            """
            SELECT coarse_cell_id, time_bucket, transport, operator_code, method_version,
                   sample_count_band, median_download_mbps, p25_download_mbps, p75_download_mbps,
                   median_upload_mbps, median_latency_ms, confidence_band
            FROM public_crowd_tile
            ORDER BY coarse_cell_id ASC, time_bucket ASC, transport ASC
            """.trimIndent()
        ) { rs, _ ->
            PublicCrowdTile(
                coarseCellId = rs.getString("coarse_cell_id"),
                timeBucket = rs.getString("time_bucket"),
                transport = NetworkTransport.valueOf(rs.getString("transport")),
                operatorCode = rs.getString("operator_code"),
                sampleCountBand = rs.getString("sample_count_band"),
                medianDownloadMbps = rs.getObject("median_download_mbps")?.let { (it as Number).toDouble() },
                p25DownloadMbps = rs.getObject("p25_download_mbps")?.let { (it as Number).toDouble() },
                p75DownloadMbps = rs.getObject("p75_download_mbps")?.let { (it as Number).toDouble() },
                medianUploadMbps = rs.getObject("median_upload_mbps")?.let { (it as Number).toDouble() },
                medianLatencyMs = rs.getObject("median_latency_ms")?.let { (it as Number).toDouble() },
                methodVersion = rs.getString("method_version"),
                confidenceBand = ConfidenceBand.valueOf(rs.getString("confidence_band"))
            )
        }
    }

    override fun clearAll() {
        jdbc.update("DELETE FROM public_crowd_tile")
        jdbc.update("DELETE FROM crowd_contribution_raw")
    }
}
