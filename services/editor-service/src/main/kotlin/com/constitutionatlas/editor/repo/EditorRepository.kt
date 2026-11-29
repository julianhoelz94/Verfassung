package com.constitutionatlas.editor.repo

import com.constitutionatlas.editor.api.ChangeRecordRequest
import com.constitutionatlas.editor.api.DraftArticleDto
import com.constitutionatlas.editor.api.EditSessionDto
import com.constitutionatlas.editor.api.EditSessionStatus
import com.constitutionatlas.editor.api.EditSessionSummaryDto
import com.constitutionatlas.editor.api.SearchIndexStatus
import com.constitutionatlas.editor.service.DomainEvents
import com.constitutionatlas.platform.scalarText
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

@Repository
class EditorRepository(
    private val jdbc: JdbcTemplate,
    private val objectMapper: ObjectMapper,
) {
    /** Tests whether the session has a pinned structured source. */
    fun hasStructuredDraft(sessionId: UUID): Boolean = (jdbc.queryForObject("SELECT COUNT(*) FROM structured_draft_sources WHERE session_id = ?", Int::class.java, sessionId) ?: 0) > 0

    /** Creates an open edit session for the actor and source version and returns its ID. */
    fun insertSession(actorId: UUID, versionId: UUID, hopKind: String?): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO edit_sessions (id, actor_id, version_id, status, hop_kind) VALUES (?, ?, ?, ?, ?)",
            id,
            actorId,
            versionId,
            EditSessionStatus.OPEN.toJson(),
            hopKind,
        )
        return id
    }

    /** Loads the session with its revision count, or null when the ID is unknown. */
    fun findSession(sessionId: UUID): EditSessionDto? {
        val session = jdbc.query(
            """
            SELECT id, actor_id, version_id, status, hop_kind
            FROM edit_sessions
            WHERE id = ?
            """.trimIndent(),
            { rs, _ ->
                EditSessionDto(
                    id = rs.getObject("id", UUID::class.java),
                    actorId = rs.getObject("actor_id", UUID::class.java),
                    versionId = rs.getObject("version_id", UUID::class.java),
                    status = EditSessionStatus.fromDb(rs.getString("status")),
                    revisionCount = 0,
                    hopKind = rs.getString("hop_kind"),
                )
            },
            sessionId,
        ).firstOrNull() ?: return null
        val revisionCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM edit_revisions WHERE session_id = ?",
            Int::class.java,
            sessionId,
        ) ?: 0
        return session.copy(revisionCount = revisionCount)
    }

    /** Lists non-discarded sessions in descending update order, filtering archive state before pagination. */
    fun listSessions(status: EditSessionStatus?, openedBy: UUID?, versionId: UUID?, limit: Int, offset: Int, archived: Boolean = false): List<EditSessionSummaryDto> {
        val sql = StringBuilder(
            """
            SELECT s.id, s.actor_id, s.version_id, s.status, s.hop_kind, s.created_at, s.updated_at,
              (
                SELECT COUNT(DISTINCT c.article_id)
                FROM draft_changes c
                WHERE c.session_id = s.id AND c.article_id IS NOT NULL
              ) AS changed_article_count
            FROM edit_sessions s
            WHERE s.status <> 'discarded' AND (s.archived_at IS NOT NULL) = ?
            """.trimIndent(),
        )
        val args = mutableListOf<Any>(archived)
        if (status != null) {
            sql.append(" AND s.status = ?")
            args.add(status.toJson())
        }
        if (openedBy != null) {
            sql.append(" AND s.actor_id = ?")
            args.add(openedBy)
        }
        if (versionId != null) {
            sql.append(" AND s.version_id = ?")
            args.add(versionId)
        }
        sql.append(" ORDER BY s.updated_at DESC, s.id DESC LIMIT ? OFFSET ?")
        args.add(limit)
        args.add(offset)
        return jdbc.query(sql.toString(), { rs, _ ->
            EditSessionSummaryDto(
                id = rs.getObject("id", UUID::class.java),
                versionId = rs.getObject("version_id", UUID::class.java),
                status = EditSessionStatus.fromDb(rs.getString("status")),
                openedBy = rs.getObject("actor_id", UUID::class.java),
                openedAt = toInstant(rs.getTimestamp("created_at")),
                updatedAt = toInstant(rs.getTimestamp("updated_at")),
                changedArticleCount = rs.getInt("changed_article_count"),
                hopKind = rs.getString("hop_kind"),
            )
        }, *args.toTypedArray())
    }

    /** Appends the draft change payload and updates the session's modification time. */
    fun insertChange(sessionId: UUID, articleId: UUID?, changeKind: String, payload: Any) {
        jdbc.update(
            """
            INSERT INTO draft_changes (id, session_id, article_id, change_kind, payload)
            VALUES (?, ?, ?, ?, ?::jsonb)
            """.trimIndent(),
            UUID.randomUUID(),
            sessionId,
            articleId,
            changeKind,
            objectMapper.writeValueAsString(payload),
        )
        jdbc.update("UPDATE edit_sessions SET updated_at = NOW() WHERE id = ?", sessionId)
    }

    /** Returns the next revision number after the highest sequence for this session. */
    fun nextRevisionSequence(sessionId: UUID): Int {
        val max = jdbc.queryForObject(
            "SELECT COALESCE(MAX(sequence), 0) FROM edit_revisions WHERE session_id = ?",
            Int::class.java,
            sessionId,
        ) ?: 0
        return max + 1
    }

    /** Stores the serialized snapshot at the supplied session sequence. */
    fun insertRevision(sessionId: UUID, sequence: Int, snapshot: Any) {
        jdbc.update(
            """
            INSERT INTO edit_revisions (id, session_id, sequence, snapshot)
            VALUES (?, ?, ?, ?::jsonb)
            """.trimIndent(),
            UUID.randomUUID(),
            sessionId,
            sequence,
            objectMapper.writeValueAsString(snapshot),
        )
    }

    /** Finds the most recently updated in-progress session for the same actor, version and hop kind. */
    fun findOpenSession(actorId: UUID, versionId: UUID, hopKind: String?): UUID? {
        val statuses = EditSessionStatus.inProgress
        val placeholders = statuses.joinToString(",") { "?" }
        return jdbc.query(
            """
            SELECT id FROM edit_sessions
            WHERE actor_id = ? AND version_id = ? AND hop_kind IS NOT DISTINCT FROM ? AND status IN ($placeholders)
            ORDER BY updated_at DESC
            LIMIT 1
            """.trimIndent(),
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            *listOf<Any?>(actorId, versionId, hopKind).plus(statuses.map { it.toJson() }).toTypedArray(),
        ).firstOrNull()
    }

    /** Sets or clears the archive timestamp, preserving the original timestamp on repeated archive requests. */
    fun setArchived(sessionId: UUID, archived: Boolean) {
        jdbc.update("UPDATE edit_sessions SET archived_at = CASE WHEN ? THEN COALESCE(archived_at, NOW()) ELSE NULL END WHERE id = ?", archived, sessionId)
    }

    /** Persists the workflow state and touches the session's modification time. */
    fun updateStatus(sessionId: UUID, status: EditSessionStatus) {
        jdbc.update(
            "UPDATE edit_sessions SET status = ?, updated_at = NOW() WHERE id = ?",
            status.toJson(),
            sessionId,
        )
    }

    /** Trims and stores the editorial publication comment. */
    fun recordPublishComment(sessionId: UUID, comment: String) {
        jdbc.update("UPDATE edit_sessions SET publish_comment = ?, updated_at = NOW() WHERE id = ?", comment.trim(), sessionId)
    }

    /** Reads the saved publication comment, if present. */
    fun publishComment(sessionId: UUID): String? = jdbc.query(
        "SELECT publish_comment FROM edit_sessions WHERE id = ?",
        { rs, _ -> rs.getString("publish_comment") },
        sessionId,
    ).firstOrNull()

    /** Stores the legal amendment request as JSON on the session. */
    fun recordChangeRecord(sessionId: UUID, record: ChangeRecordRequest) {
        val stable = record.copy(changes = record.changes.map { change -> change.copy(id = change.id ?: UUID.randomUUID()) })
        jdbc.update(
            "UPDATE edit_sessions SET change_record = ?::jsonb, updated_at = NOW() WHERE id = ?",
            objectMapper.writeValueAsString(stable),
            sessionId,
        )
    }

    /** Reads the legal amendment request previously saved for publication. */
    fun changeRecord(sessionId: UUID): ChangeRecordRequest? = jdbc.query(
        "SELECT change_record::text FROM edit_sessions WHERE id = ?",
        { rs, _ -> rs.getString(1)?.let { objectMapper.readValue(it, ChangeRecordRequest::class.java) } },
        sessionId,
    ).firstOrNull()

    /** Returns the most recent revision's serialized snapshot. */
    fun latestSnapshot(sessionId: UUID): String? =
        jdbc.query(
            """
            SELECT snapshot::text
            FROM edit_revisions
            WHERE session_id = ?
            ORDER BY sequence DESC
            LIMIT 1
            """.trimIndent(),
            { rs, _ -> rs.getString(1) },
            sessionId,
        ).firstOrNull()

    /** Returns the newest saved title and body for each edited article. */
    fun listLatestDrafts(sessionId: UUID): List<DraftArticleDto> =
        jdbc.query(
            """
            SELECT DISTINCT ON (article_id) article_id, payload
            FROM draft_changes
            WHERE session_id = ? AND change_kind = 'save' AND article_id IS NOT NULL
            ORDER BY article_id, created_at DESC
            """.trimIndent(),
            { rs, _ ->
                val articleId = rs.getObject("article_id", UUID::class.java)
                val node = objectMapper.readTree(rs.getString("payload"))
                DraftArticleDto(
                    articleId = articleId,
                    title = node.path("title").asString(""),
                    body = node.path("body").asString(""),
                )
            },
            sessionId,
        )

    /** Records an event with its serialized payload and optional delivery timestamp. */
    fun insertOutboxEvent(
        sessionId: UUID,
        eventName: String,
        payload: Map<String, Any?>,
        publishedAt: Instant? = null,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO outbox_events (id, session_id, event_name, payload, published_at)
            VALUES (?, ?, ?, ?::jsonb, ?)
            """.trimIndent(),
            id,
            sessionId,
            eventName,
            objectMapper.writeValueAsString(payload),
            publishedAt?.let { Timestamp.from(it) },
        )
        return id
    }

    /** Reconstructs publication details from the latest session publication event. */
    fun findPublishedPreview(sessionId: UUID): PublishedPreview? =
        jdbc.query(
            """
            SELECT payload
            FROM outbox_events
            WHERE session_id = ? AND event_name = ?
            ORDER BY created_at DESC
            LIMIT 1
            """.trimIndent(),
            { rs, _ ->
                val node = objectMapper.readTree(rs.getString("payload"))
                val source = node.path("sourceVersionId").asString("")
                val next = node.path("newVersionId").asString("")
                if (source.isBlank() || next.isBlank()) {
                    null
                } else {
                    val labelNode = node.get("versionLabel")
                    PublishedPreview(
                        sourceVersionId = UUID.fromString(source),
                        newVersionId = UUID.fromString(next),
                        versionLabel = if (labelNode == null || labelNode.isNull) null else labelNode.scalarText(),
                        unitMapping = node.get("unitMapping")?.takeIf { it.isObject }?.properties()?.asSequence()?.associate { it.key to it.value.scalarText() },
                        sourceGeneration = node.get("sourceGeneration")?.takeUnless { it.isNull }?.asLong(0L),
                        settingsRevisionId = node.get("settingsRevisionId")?.takeUnless { it.isNull }?.scalarText()?.let(UUID::fromString),
                    )
                }
            },
            sessionId,
            DomainEvents.VERSION_PUBLISHED,
        ).firstOrNull()

    /** Reads the latest search reindex event to determine delivery status. */
    fun searchIndexStatus(sessionId: UUID): SearchIndexStatus? {
        val row = jdbc.query(
            """
            SELECT published_at, last_error
            FROM outbox_events
            WHERE session_id = ? AND event_name = ?
            ORDER BY created_at DESC
            LIMIT 1
            """.trimIndent(),
            { rs, _ ->
                Pair(rs.getTimestamp("published_at"), rs.getString("last_error"))
            },
            sessionId,
            DomainEvents.SEARCH_REINDEX_REQUESTED,
        ).firstOrNull() ?: return null
        if (row.first != null) {
            return SearchIndexStatus.READY
        }
        if (!row.second.isNullOrBlank()) {
            return SearchIndexStatus.FAILED
        }
        return SearchIndexStatus.PENDING
    }

    /** Reports the delivery state of the most recent amendment action. */
    fun amendmentActionStatus(sessionId: UUID): SearchIndexStatus? {
        val row = jdbc.query(
            """
            SELECT published_at, last_error FROM outbox_events
            WHERE session_id = ? AND event_name IN (?, ?)
            ORDER BY created_at DESC LIMIT 1
            """.trimIndent(),
            { rs, _ -> Pair(rs.getTimestamp("published_at"), rs.getString("last_error")) },
            sessionId,
            DomainEvents.AMENDMENT_LINK_REQUESTED,
            DomainEvents.REVIEW_STATUS_REFRESH_REQUESTED,
        ).firstOrNull() ?: return null
        return when {
            row.first != null -> SearchIndexStatus.READY
            !row.second.isNullOrBlank() -> SearchIndexStatus.FAILED
            else -> SearchIndexStatus.PENDING
        }
    }

    /** Locks up to the requested number of pending reindex events, skipping claimed rows. */
    fun claimUnpublishedSearchReindex(limit: Int): List<UUID> =
        jdbc.query(
            """
            SELECT id
            FROM outbox_events
            WHERE event_name = ? AND published_at IS NULL
            ORDER BY created_at
            LIMIT ?
            FOR UPDATE SKIP LOCKED
            """.trimIndent(),
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            DomainEvents.SEARCH_REINDEX_REQUESTED,
            limit,
        )

    /** Locks pending amendment actions for delivery and returns their event payloads. */
    fun claimUnpublishedAmendmentActions(limit: Int): List<PendingAmendmentAction> =
        jdbc.query(
            """
            SELECT id, session_id, event_name, payload
            FROM outbox_events
            WHERE event_name IN (?, ?) AND published_at IS NULL
            ORDER BY created_at
            LIMIT ?
            FOR UPDATE SKIP LOCKED
            """.trimIndent(),
            { rs, _ ->
                PendingAmendmentAction(
                    id = rs.getObject("id", UUID::class.java),
                    sessionId = rs.getObject("session_id", UUID::class.java),
                    eventName = rs.getString("event_name"),
                    payload = objectMapper.readTree(rs.getString("payload")),
                )
            },
            DomainEvents.AMENDMENT_LINK_REQUESTED,
            DomainEvents.REVIEW_STATUS_REFRESH_REQUESTED,
            limit,
        )

    /** Marks a queued action delivered and clears its last failure. */
    fun markOutboxPublished(id: UUID) {
        jdbc.update(
            """
            UPDATE outbox_events
            SET published_at = NOW(), last_error = NULL
            WHERE id = ?
            """.trimIndent(),
            id,
        )
    }

    /** Records a failed delivery attempt on the outbox event. */
    fun markOutboxFailed(id: UUID, error: String) {
        jdbc.update(
            """
            UPDATE outbox_events
            SET last_error = ?, attempt_count = attempt_count + 1
            WHERE id = ?
            """.trimIndent(),
            error.take(2000),
            id,
        )
    }
}

data class PublishedPreview(
    val sourceVersionId: UUID,
    val newVersionId: UUID,
    val versionLabel: String?,
    val unitMapping: Map<String, String>? = null,
    val sourceGeneration: Long? = null,
    val settingsRevisionId: UUID? = null,
)

data class PendingAmendmentAction(
    val id: UUID,
    val sessionId: UUID,
    val eventName: String,
    val payload: JsonNode,
)

/** Converts a nullable SQL timestamp to an instant, using the epoch when absent. */
private fun toInstant(value: Timestamp?): Instant = value?.toInstant() ?: Instant.EPOCH
