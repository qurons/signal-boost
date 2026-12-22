package ai.signalboost.backend

import ai.signalboost.backend.crowd.CrowdAggregationEngine
import ai.signalboost.backend.crowd.CrowdContribution
import ai.signalboost.backend.crowd.JdbcCrowdRepository
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.RadioTechnology
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.nio.file.Path

class JdbcCrowdRepositoryTest {

    private fun createH2JdbcTemplate(): JdbcTemplate {
        val ds = DriverManagerDataSource(
            "jdbc:h2:mem:crowd_v2_${System.nanoTime()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "sa",
            ""
        )
        val jdbc = JdbcTemplate(ds)
        // H2 2.x PostgreSQL mode does not pre-register the PostgreSQL shorthand TIMESTAMPTZ alias.
        jdbc.execute("CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE")
        val sqlPath = Path.of("db/schema/V2__crowd_aggregation_tables.sql")
            .takeIf { it.toFile().exists() }
            ?: Path.of("backend/db/schema/V2__crowd_aggregation_tables.sql")
        val sql = sqlPath.toFile().readText(Charsets.UTF_8)
        for (stmt in sql.split(";")) {
            val trimmed = stmt.lines()
                .filterNot { it.trim().startsWith("--") }
                .joinToString("\n")
                .trim()
            if (trimmed.isNotEmpty()) {
                jdbc.execute(trimmed)
            }
        }
        return jdbc
    }

    @Test
    fun `V2 SQL schema enforces consent_granted=TRUE and persists raw vs public tiles separately`() {
        val jdbc = createH2JdbcTemplate()
        val repo = JdbcCrowdRepository(jdbc)
        val engine = CrowdAggregationEngine()

        // 1. Database-level CHECK constraint rejects non-consented row
        assertThrows(DataIntegrityViolationException::class.java) {
            repo.saveContribution(
                CrowdContribution(
                    sessionId = "no-consent-db-1",
                    contributorBucketHash = "c-0",
                    coarseCellId = "h3-tashkent-01",
                    timeBucket = "2026-12-22T10:00Z/PT1H",
                    transport = NetworkTransport.CELLULAR,
                    deviceFamily = "Pixel 8",
                    consentGranted = false
                )
            )
        }

        // 2. Save 10 consented contributions + 1 duplicate sessionId
        for (i in 1..10) {
            repo.saveContribution(
                CrowdContribution(
                    sessionId = "jdbc-sess-$i",
                    contributorBucketHash = "jdbc-contrib-${i % 5}",
                    coarseCellId = "h3-tashkent-01",
                    timeBucket = "2026-12-22T10:00Z/PT1H",
                    transport = NetworkTransport.CELLULAR,
                    radioTechnology = RadioTechnology.LTE,
                    operatorCode = "UZ-OP-1",
                    deviceFamily = if (i % 2 == 0) "Pixel 8" else "Galaxy S24",
                    downloadBps = 22_000_000L,
                    uploadBps = 8_000_000L,
                    latencyMs = 29.0,
                    consentGranted = true
                )
            )
        }
        // Duplicate sessionId is idempotently ignored
        repo.saveContribution(repo.listContributions().first())
        assertEquals(10, repo.listContributions().size)

        // 3. Aggregate and persist to public_crowd_tile
        val aggregated = engine.aggregate(repo.listContributions())
        assertEquals(1, aggregated.publicTiles.size)
        repo.replacePublicTiles(aggregated.publicTiles)

        val storedTiles = repo.listPublicTiles()
        assertEquals(1, storedTiles.size)
        assertEquals("h3-tashkent-01", storedTiles.single().coarseCellId)
        assertEquals("10-24", storedTiles.single().sampleCountBand)
        assertEquals(22.0, storedTiles.single().medianDownloadMbps!!, 1e-6)
    }
}
