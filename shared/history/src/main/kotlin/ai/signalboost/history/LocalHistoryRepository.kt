package ai.signalboost.history

import ai.signalboost.ai.AiExplanation
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.RetestComparison
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Offline-first local history repository abstraction (FR-HIS-001, FR-HIS-002).
 */

@Serializable
data class StoredSessionRecord(
    val session: DiagnosticSession,
    val explanation: AiExplanation? = null,
    val comparison: RetestComparison? = null
)

interface LocalHistoryRepository {
    suspend fun save(record: StoredSessionRecord)
    suspend fun getById(sessionId: String): StoredSessionRecord?
    suspend fun list(limit: Int = 50): List<StoredSessionRecord>
    suspend fun deleteById(sessionId: String): Boolean
    suspend fun deleteAll()
}

class InMemoryHistoryRepository : LocalHistoryRepository {
    private val store = linkedMapOf<String, StoredSessionRecord>()

    override suspend fun save(record: StoredSessionRecord) {
        store[record.session.sessionId] = record
    }

    override suspend fun getById(sessionId: String): StoredSessionRecord? = store[sessionId]

    override suspend fun list(limit: Int): List<StoredSessionRecord> =
        store.values.sortedByDescending { it.session.startedAtIso }.take(limit)

    override suspend fun deleteById(sessionId: String): Boolean = store.remove(sessionId) != null

    override suspend fun deleteAll() {
        store.clear()
    }
}

/**
 * Atomic file-backed JSON repository for offline local persistence on Android/JVM.
 */
class FileJsonHistoryRepository(
    private val storageFile: File,
    private val json: Json = Json { ignoreUnknownKeys = true; prettyPrint = false }
) : LocalHistoryRepository {

    @Synchronized
    private fun readAll(): MutableMap<String, StoredSessionRecord> {
        if (!storageFile.exists() || storageFile.length() == 0L) return linkedMapOf()
        return runCatching {
            val list = json.decodeFromString<List<StoredSessionRecord>>(storageFile.readText(Charsets.UTF_8))
            list.associateBy { it.session.sessionId }.toMutableMap()
        }.getOrElse { linkedMapOf() }
    }

    @Synchronized
    private fun writeAll(map: Map<String, StoredSessionRecord>) {
        storageFile.parentFile?.mkdirs()
        val temp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        temp.writeText(json.encodeToString(map.values.toList()), Charsets.UTF_8)
        if (storageFile.exists()) storageFile.delete()
        temp.renameTo(storageFile)
    }

    override suspend fun save(record: StoredSessionRecord) {
        val all = readAll()
        all[record.session.sessionId] = record
        writeAll(all)
    }

    override suspend fun getById(sessionId: String): StoredSessionRecord? = readAll()[sessionId]

    override suspend fun list(limit: Int): List<StoredSessionRecord> =
        readAll().values.sortedByDescending { it.session.startedAtIso }.take(limit)

    override suspend fun deleteById(sessionId: String): Boolean {
        val all = readAll()
        val removed = all.remove(sessionId) != null
        if (removed) writeAll(all)
        return removed
    }

    override suspend fun deleteAll() {
        if (storageFile.exists()) storageFile.delete()
    }
}
