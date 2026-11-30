package com.constitutionatlas.ingestion.repo

import com.constitutionatlas.ingestion.api.CreateMigrationRun
import com.constitutionatlas.ingestion.api.MigrationItem
import com.constitutionatlas.ingestion.api.StageMigrationItem
import com.constitutionatlas.platform.scalarText
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@Repository
class MigrationRepository(private val jdbc: JdbcTemplate, private val mapper: ObjectMapper) {
    /** Acquires a transaction-scoped PostgreSQL advisory lock for a stable migration identity. */
    fun lock(key: String) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", { _, _ -> Unit }, key)
    }

    /** Persists a source manifest and checksum under the owner's run key and returns its generated identity. */
    fun create(owner: UUID, request: CreateMigrationRun, hash: String): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO migration_runs(id, owner_id, run_key, manifest, manifest_sha256) VALUES (?, ?, ?, ?::jsonb, ?)", id, owner, request.runKey, mapper.writeValueAsString(request), hash)
        return id
    }

    /** Returns the run identity and manifest checksum for an owner-scoped run key. */
    fun byKey(owner: UUID, key: String): Pair<UUID, String>? = jdbc.query("SELECT id, manifest_sha256 FROM migration_runs WHERE owner_id = ? AND run_key = ?", { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getString(2) }, owner, key).firstOrNull()

    /** Returns a migration run's owner, or null when the run does not exist. */
    fun owner(id: UUID): UUID? = jdbc.query("SELECT owner_id FROM migration_runs WHERE id = ?", { rs, _ -> rs.getObject(1, UUID::class.java) }, id).firstOrNull()

    /** Lists the newest 100 run identities, restricting non-staff callers to the supplied owner. */
    fun list(owner: UUID, staff: Boolean): List<UUID> = if (staff) jdbc.query("SELECT id FROM migration_runs ORDER BY created_at DESC, id LIMIT 100", { rs, _ -> rs.getObject(1, UUID::class.java) }) else jdbc.query("SELECT id FROM migration_runs WHERE owner_id = ? ORDER BY created_at DESC, id LIMIT 100", { rs, _ -> rs.getObject(1, UUID::class.java) }, owner)

    /** Deserializes the persisted source manifest for an existing migration run. */
    fun manifest(id: UUID): CreateMigrationRun = jdbc.queryForObject("SELECT manifest FROM migration_runs WHERE id = ?", { rs, _ -> mapper.readValue(rs.getString(1), CreateMigrationRun::class.java) }, id)!!

    /** Loads a run's resource identities, dependencies, state, and outcomes ordered by source key. */
    fun items(run: UUID): List<MigrationItem> = jdbc.query("SELECT * FROM migration_items WHERE run_id = ? ORDER BY source_key", { rs, _ ->
        MigrationItem(
            rs.getObject("id", UUID::class.java), rs.getString("source_key"), rs.getString("kind"), rs.getString("request_sha256"),
            mapper.readTree(rs.getString("dependencies")).toList().map { it.scalarText() }, rs.getString("state"), mapper.readTree(rs.getString("result")), rs.getInt("attempts"), rs.getString("error"),
        )
    }, run)

    /** Deserializes the staged resource payload for an existing migration item. */
    fun payload(id: UUID): JsonNode = jdbc.queryForObject("SELECT payload FROM migration_items WHERE id = ?", { rs, _ -> mapper.readTree(rs.getString(1)) }, id)!!

    /** Persists a staged resource with its checksum and dependency keys and returns its generated identity. */
    fun insert(run: UUID, request: StageMigrationItem, hash: String): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO migration_items(id, run_id, source_key, kind, request_sha256, payload, dependencies) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?::jsonb)", id, run, request.sourceKey, request.kind, hash, mapper.writeValueAsString(request.payload), mapper.writeValueAsString(request.dependencies))
        return id
    }

    /**
     * Claims an eligible or stale item, increments its attempt number, and records the actor in the same
     * transaction.
     */
    @Transactional
    fun claim(id: UUID, actor: UUID): Int? {
        val number = jdbc.query("UPDATE migration_items SET state = 'preparing', attempts = attempts + 1, error = NULL, updated_at = NOW() WHERE id = ? AND (state IN ('staged', 'blocked', 'failed') OR (state = 'preparing' AND updated_at < NOW() - INTERVAL '2 minutes')) RETURNING attempts", { rs, _ -> rs.getInt(1) }, id).firstOrNull() ?: return null
        jdbc.update("INSERT INTO migration_item_attempts(item_id, attempt_number, actor_id) VALUES (?, ?, ?)", id, number, actor)
        return number
    }

    /** Finishes the attempt record and updates the item only if that attempt still owns its preparing state. */
    @Transactional
    fun finishAttempt(id: UUID, number: Int, state: String, result: JsonNode, error: String? = null) {
        jdbc.update("UPDATE migration_item_attempts SET state = ?, error = ?, finished_at = NOW() WHERE item_id = ? AND attempt_number = ?", state, error, id, number)
        jdbc.update("UPDATE migration_items SET state = ?, result = ?::jsonb, error = ?, updated_at = NOW() WHERE id = ? AND state = 'preparing' AND attempts = ?", state, mapper.writeValueAsString(result), error, id, number)
    }

    /** Records unresolved dependencies only for an item still staged, blocked, or failed. */
    fun block(id: UUID, error: String) {
        jdbc.update("UPDATE migration_items SET state = 'blocked', error = ? WHERE id = ? AND state IN ('staged', 'blocked', 'failed')", error, id)
    }

    /** Pages preparation attempts newest first and supplies the next offset when another row exists. */
    fun attempts(id: UUID, offset: Int, limit: Int): com.constitutionatlas.ingestion.api.MigrationAttemptPage {
        val rows = jdbc.query("SELECT attempt_number, actor_id, state, error, started_at, finished_at FROM migration_item_attempts WHERE item_id = ? ORDER BY attempt_number DESC LIMIT ? OFFSET ?", { rs, _ -> com.constitutionatlas.ingestion.api.MigrationAttempt(rs.getInt(1), rs.getObject(2, UUID::class.java), rs.getString(3), rs.getString(4), rs.getObject(5, java.time.OffsetDateTime::class.java), rs.getObject(6, java.time.OffsetDateTime::class.java)) }, id, limit + 1, offset)
        return com.constitutionatlas.ingestion.api.MigrationAttemptPage(rows.take(limit), if (rows.size > limit) offset + limit else null)
    }

    /** Stores an item's state, result JSON, and optional error after initial staging. */
    fun finish(id: UUID, state: String, result: JsonNode, error: String? = null) {
        jdbc.update("UPDATE migration_items SET state = ?, result = ?::jsonb, error = ?, updated_at = NOW() WHERE id = ?", state, mapper.writeValueAsString(result), error, id)
    }

    /** Removes captured base64 bytes from the staged payload only after the item is prepared. */
    fun scrubCapture(id: UUID) {
        jdbc.update("UPDATE migration_items SET payload = payload - 'fileBase64' WHERE id = ? AND state = 'prepared'", id)
    }
}
