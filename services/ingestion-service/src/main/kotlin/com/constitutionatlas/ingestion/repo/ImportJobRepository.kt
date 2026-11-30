package com.constitutionatlas.ingestion.repo

import com.constitutionatlas.ingestion.api.ImportErrorDto
import com.constitutionatlas.ingestion.api.ImportJobDto
import com.constitutionatlas.ingestion.api.ImportRequest
import com.constitutionatlas.ingestion.api.ReviewDecisionDto
import com.constitutionatlas.platform.OrderedSnapshot
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@Repository
class ImportJobRepository(
    private val jdbc: JdbcTemplate,
    private val objectMapper: ObjectMapper,
    private val publicationOutbox: ImportPublicationOutbox,
) {
    /**
     * Inserts a pending-review job and returns its identity, or null when an idempotency constraint wins a
     * concurrent insert.
     */
    fun insertPending(payload: Any, submittedBy: UUID, batchId: UUID? = null, idempotencyKey: String? = null, checksum: String? = null): UUID? {
        val id = UUID.randomUUID()
        val inserted = jdbc.update(
            "INSERT INTO import_jobs (id, status, payload, submitted_by, batch_id, idempotency_key, payload_sha256) VALUES (?, 'pending_review', ?::jsonb, ?, ?, ?, ?) ON CONFLICT DO NOTHING",
            id,
            objectMapper.writeValueAsString(payload),
            submittedBy,
            batchId,
            idempotencyKey,
            checksum,
        )
        return if (inserted == 1) id else null
    }

    /** Persists an import batch owned by the supplied principal and returns its generated identity. */
    fun createBatch(ownerId: UUID): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO import_batches (id, owner_id) VALUES (?, ?)", id, ownerId)
        return id
    }

    /** Returns the owner of a non-expired batch, or null when no accessible batch row remains. */
    fun batchOwner(batchId: UUID): UUID? = jdbc.query(
        "SELECT owner_id FROM import_batches WHERE id = ? AND expires_at > NOW()",
        { rs, _ -> rs.getObject("owner_id", UUID::class.java) },
        batchId,
    ).firstOrNull()

    /** Locks a non-expired batch row and returns its owner for serialized item admission. */
    fun batchOwnerForUpdate(batchId: UUID): UUID? = jdbc.query(
        "SELECT owner_id FROM import_batches WHERE id = ? AND expires_at > NOW() FOR UPDATE",
        { rs, _ -> rs.getObject("owner_id", UUID::class.java) },
        batchId,
    ).firstOrNull()

    /** Loads a batch's jobs in creation and identity order. */
    fun batchItems(batchId: UUID): List<ImportJobDto> = jdbc.query(
        "SELECT id FROM import_jobs WHERE batch_id = ? ORDER BY created_at, id",
        { rs, _ -> rs.getObject("id", UUID::class.java) },
        batchId,
    ).mapNotNull(::find)

    /** Returns the batch-scoped idempotent job together with its recorded payload checksum. */
    fun findBatchItem(batchId: UUID, idempotencyKey: String): Pair<ImportJobDto, String?>? = jdbc.query(
        "SELECT id, payload_sha256 FROM import_jobs WHERE batch_id = ? AND idempotency_key = ?",
        { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("payload_sha256") },
        batchId,
        idempotencyKey,
    ).firstOrNull()?.let { (id, hash) -> find(id)?.let { it to hash } }

    /** Returns a submitter-scoped direct-import receipt and checksum outside any batch. */
    fun findDirectItem(submittedBy: UUID, idempotencyKey: String): Pair<ImportJobDto, String?>? = jdbc.query(
        "SELECT id, payload_sha256 FROM import_jobs WHERE batch_id IS NULL AND submitted_by = ? AND idempotency_key = ?",
        { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("payload_sha256") },
        submittedBy,
        idempotencyKey,
    ).firstOrNull()?.let { (id, hash) -> find(id)?.let { it to hash } }

    /**
     * Atomically marks a publishing import complete and enqueues its audit and search events, rejecting an
     * invalid publication state.
     */
    @Transactional
    fun complete(jobId: UUID, versionId: UUID, actorId: UUID) {
        val request = request(jobId) ?: error("Import payload missing")
        val approvedBy = find(jobId)?.approvedBy ?: error("Approved reviewer missing")
        check(
            jdbc.update(
                "UPDATE import_jobs SET status = 'completed', version_id = ?, published_at = NOW(), updated_at = NOW() WHERE id = ? AND status = 'publishing'",
                versionId,
                jobId,
            ) == 1,
        ) { "Import was not publishing" }
        publicationOutbox.enqueue(
            jobId,
            "audit_publish",
            mapOf(
                "actorId" to actorId,
                "action" to "import.published",
                "entityType" to "import_job",
                "entityId" to jobId,
                "payload" to mapOf(
                    "decision" to "approved",
                    "approvedBy" to approvedBy,
                    "sourceUrl" to request.sourceUrl,
                    "gazetteReference" to request.gazetteReference,
                    "versionId" to versionId,
                    "outcome" to "published",
                ),
            ),
        )
        publicationOutbox.enqueue(jobId, "search_reindex", mapOf("versionId" to versionId))
    }

    /**
     * Claims eligible or stale preparation with a fresh attempt identity and clears prior preparation-failure
     * diagnostics.
     */
    @Transactional
    fun claimPreparation(jobId: UUID, actorId: UUID): UUID? {
        val attempt = UUID.randomUUID()
        val changed = jdbc.update(
            "UPDATE import_jobs SET status = 'preparing', prepared_by = ?, preparation_attempt = ?, updated_at = NOW() WHERE id = ? AND (status IN ('pending_review', 'failed') OR (status = 'preparing' AND updated_at < NOW() - INTERVAL '2 minutes')) AND approved_by IS NULL AND archived_at IS NULL",
            actorId,
            attempt,
            jobId,
        ) == 1
        if (changed) jdbc.update("DELETE FROM import_errors WHERE import_job_id = ? AND code = 'PREPARATION_FAILED'", jobId)
        return attempt.takeIf { changed }
    }

    /** Records editor confirmation only while the job is pending review and has no reserved version. */
    fun confirmOutline(jobId: UUID, actorId: UUID): Boolean = jdbc.update(
        "UPDATE import_jobs SET outline_confirmed_by = ?, outline_confirmed_at = NOW(), updated_at = NOW() WHERE id = ? AND status = 'pending_review' AND version_id IS NULL",
        actorId,
        jobId,
    ) == 1

    /** Reports whether the job has a recorded outline confirmer, returning false for an unknown job. */
    fun isOutlineConfirmed(jobId: UUID): Boolean = jdbc.query(
        "SELECT outline_confirmed_by IS NOT NULL FROM import_jobs WHERE id = ?",
        { rs, _ -> rs.getBoolean(1) },
        jobId,
    ).firstOrNull() ?: false

    /** Pins a version to the current preparation attempt and rejects a competing or changed reservation. */
    fun reserveVersion(jobId: UUID, versionId: UUID, attempt: UUID) {
        check(jdbc.update("UPDATE import_jobs SET version_id = ? WHERE id = ? AND status = 'preparing' AND preparation_attempt = ? AND (version_id IS NULL OR version_id = ?)", versionId, jobId, attempt, versionId) == 1) { "Import draft reservation changed" }
    }

    /** Returns the matching active preparation attempt to pending review with its prepared version. */
    fun prepared(jobId: UUID, versionId: UUID, attempt: UUID) {
        jdbc.update("UPDATE import_jobs SET status = 'pending_review', version_id = ?, updated_at = NOW() WHERE id = ? AND status = 'preparing' AND preparation_attempt = ?", versionId, jobId, attempt)
    }

    /**
     * Marks only the matching active attempt failed and appends its preparation diagnostic in the same
     * transaction.
     */
    @Transactional
    fun preparationFailed(jobId: UUID, attempt: UUID, message: String) {
        if (jdbc.update("UPDATE import_jobs SET status = 'failed', updated_at = NOW() WHERE id = ? AND status = 'preparing' AND preparation_attempt = ?", jobId, attempt) == 1) {
            jdbc.update("INSERT INTO import_errors (id, import_job_id, code, message) VALUES (?, ?, 'PREPARATION_FAILED', ?)", UUID.randomUUID(), jobId, message)
        }
    }

    /**
     * Pins the reviewed snapshot's generation and settings revision and records approval only for a matching
     * pending job.
     */
    @Transactional
    fun approve(jobId: UUID, actorId: UUID, snapshot: OrderedSnapshot, reason: String): Boolean {
        val changed = jdbc.update(
            "UPDATE import_jobs SET status = 'approved', approved_by = ?, approved_at = NOW(), approved_generation = ?, approved_settings_revision_id = ?, updated_at = NOW() WHERE id = ? AND status = 'pending_review' AND version_id = ?",
            actorId,
            snapshot.generation,
            snapshot.settingsRevisionId,
            jobId,
            snapshot.versionId,
        ) == 1
        if (changed) recordDecision(jobId, actorId, "approved", reason)
        return changed
    }

    /** Transitions a pending-review job to rejected and appends the review decision in the same transaction. */
    @Transactional
    fun reject(jobId: UUID, actorId: UUID, reason: String): Boolean {
        val changed = jdbc.update(
            "UPDATE import_jobs SET status = 'rejected', approved_by = ?, updated_at = NOW() WHERE id = ? AND status = 'pending_review'",
            actorId,
            jobId,
        ) == 1
        if (changed) recordDecision(jobId, actorId, "rejected", reason)
        return changed
    }

    /** Appends the actor, reason, and outcome to the import's review history. */
    private fun recordDecision(jobId: UUID, actorId: UUID, decision: String, reason: String) {
        jdbc.update(
            "INSERT INTO import_review_decisions (id, import_job_id, decision, reason, decided_by) VALUES (?, ?, ?, ?, ?)",
            UUID.randomUUID(),
            jobId,
            decision,
            reason,
            actorId,
        )
    }

    /** Returns the import's review decisions in chronological order with identity tie-breaking. */
    fun reviewDecisions(jobId: UUID): List<ReviewDecisionDto> = jdbc.query(
        "SELECT id, decision, reason, decided_by, decided_at FROM import_review_decisions WHERE import_job_id = ? ORDER BY decided_at, id",
        { rs, _ -> ReviewDecisionDto(rs.getObject("id", UUID::class.java), rs.getString("decision"), rs.getString("reason"), rs.getObject("decided_by", UUID::class.java), rs.getObject("decided_at", java.time.OffsetDateTime::class.java)) },
        jobId,
    )

    /** Transitions an approved job to publishing and records the publishing actor. */
    fun claimPublication(jobId: UUID, actorId: UUID): Boolean = jdbc.update(
        "UPDATE import_jobs SET status = 'publishing', published_by = ?, updated_at = NOW() WHERE id = ? AND status = 'approved'",
        actorId,
        jobId,
    ) == 1

    /** Restores a still-publishing job to approved and clears its publishing actor for a later retry. */
    fun publishFailed(jobId: UUID) {
        jdbc.update("UPDATE import_jobs SET status = 'approved', published_by = NULL, updated_at = NOW() WHERE id = ? AND status = 'publishing'", jobId)
    }

    /** Loads at most 50 publishing jobs untouched for two minutes for reconciliation. */
    fun stalePublications(): List<ImportJobDto> = jdbc.query(
        "SELECT id FROM import_jobs WHERE status = 'publishing' AND updated_at < NOW() - INTERVAL '2 minutes' ORDER BY updated_at LIMIT 50",
        { rs, _ -> rs.getObject("id", UUID::class.java) },
    ).mapNotNull(::find)

    /** Returns the approved content generation and settings revision when approval pins exist. */
    fun approvedFingerprint(jobId: UUID): Pair<Long, UUID?>? = jdbc.query(
        "SELECT approved_generation, approved_settings_revision_id FROM import_jobs WHERE id = ? AND approved_generation IS NOT NULL",
        { rs, _ -> rs.getLong("approved_generation") to rs.getObject("approved_settings_revision_id", UUID::class.java) },
        jobId,
    ).firstOrNull()

    /** Deserializes the job's staged import payload, returning null for an unknown job. */
    fun request(jobId: UUID): ImportRequest? = jdbc.query(
        "SELECT payload FROM import_jobs WHERE id = ?",
        { rs, _ -> objectMapper.readValue(rs.getString("payload"), ImportRequest::class.java) },
        jobId,
    ).firstOrNull()

    /** Returns the principal that submitted the import, or null for an unknown job. */
    fun submitter(jobId: UUID): UUID? = jdbc.query(
        "SELECT submitted_by FROM import_jobs WHERE id = ?",
        { rs, _ -> rs.getObject("submitted_by", UUID::class.java) },
        jobId,
    ).firstOrNull()

    /** Pages jobs by archive state and optional owner/status, newest first with stable identity ordering. */
    fun list(status: String?, limit: Int = 100, owner: UUID? = null, archived: Boolean = false, offset: Int = 0): List<ImportJobDto> {
        val sql = StringBuilder("SELECT id FROM import_jobs WHERE (archived_at IS NOT NULL) = ?")
        val args = mutableListOf<Any>(archived)
        if (status != null) {
            sql.append(" AND status = ?")
            args.add(status)
        }
        if (owner != null) {
            sql.append(" AND submitted_by = ?")
            args.add(owner)
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?")
        args.add(limit)
        args.add(offset)
        return jdbc.query(sql.toString(), { rs, _ -> rs.getObject("id", UUID::class.java) }, *args.toTypedArray()).mapNotNull(::find)
    }

    /**
     * Changes archive state only for a finished job owned by the supplied actor and reports whether it
     * matched.
     */
    fun setArchived(jobId: UUID, actorId: UUID, archived: Boolean): Boolean = jdbc.update(
        "UPDATE import_jobs SET archived_at = CASE WHEN ? THEN COALESCE(archived_at, NOW()) ELSE NULL END WHERE id = ? AND submitted_by = ? AND status IN ('completed', 'rejected', 'failed')",
        archived,
        jobId,
        actorId,
    ) == 1

    /** Marks the job failed and stores each supplied validation code and message. */
    fun fail(jobId: UUID, errors: List<Pair<String, String>>) {
        jdbc.update(
            "UPDATE import_jobs SET status = 'failed', updated_at = NOW() WHERE id = ?",
            jobId,
        )
        errors.forEach { (code, message) ->
            jdbc.update(
                "INSERT INTO import_errors (id, import_job_id, code, message) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(),
                jobId,
                code,
                message,
            )
        }
    }

    /** Appends a typed JSON staging record to the import job. */
    fun stage(jobId: UUID, recordType: String, payload: Any) {
        jdbc.update(
            "INSERT INTO import_staging_records (id, import_job_id, record_type, payload) VALUES (?, ?, ?, ?::jsonb)",
            UUID.randomUUID(),
            jobId,
            recordType,
            objectMapper.writeValueAsString(payload),
        )
    }

    /**
     * Projects a job, actor identities, available payload metadata, and persisted diagnostics into its public
     * DTO.
     */
    fun find(jobId: UUID): ImportJobDto? {
        val job = jdbc.query(
            "SELECT id, status, version_id, payload, submitted_by, prepared_by, approved_by, published_by, outline_confirmed_by FROM import_jobs WHERE id = ?",
            { rs, _ ->
                val payload = runCatching { objectMapper.readTree(rs.getString("payload")) }.getOrNull()
                JobRow(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("status"),
                    rs.getObject("version_id", UUID::class.java),
                    payload?.path("isoCode")?.asString(null)?.ifBlank { null },
                    rs.getObject("submitted_by", UUID::class.java),
                    rs.getObject("prepared_by", UUID::class.java),
                    rs.getObject("approved_by", UUID::class.java),
                    rs.getObject("published_by", UUID::class.java),
                    rs.getObject("outline_confirmed_by", UUID::class.java),
                    payload?.path("countryName")?.asString(null),
                    payload?.path("constitutionTitle")?.asString(null),
                    payload?.path("versionLabel")?.asString(null),
                )
            },
            jobId,
        ).firstOrNull() ?: return null
        val errors = jdbc.query(
            "SELECT code, message FROM import_errors WHERE import_job_id = ?",
            { rs, _ -> ImportErrorDto(rs.getString("code"), rs.getString("message")) },
            jobId,
        )
        return ImportJobDto(job.id, job.status, job.versionId, errors, job.isoCode, job.submittedBy, job.preparedBy, job.approvedBy, job.publishedBy, job.outlineConfirmedBy, job.countryName, job.constitutionTitle, job.versionLabel)
    }

    private data class JobRow(
        val id: UUID,
        val status: String,
        val versionId: UUID?,
        val isoCode: String?,
        val submittedBy: UUID?,
        val preparedBy: UUID?,
        val approvedBy: UUID?,
        val publishedBy: UUID?,
        val outlineConfirmedBy: UUID?,
        val countryName: String?,
        val constitutionTitle: String?,
        val versionLabel: String?,
    )
}
