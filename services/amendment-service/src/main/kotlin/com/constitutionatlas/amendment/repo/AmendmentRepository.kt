package com.constitutionatlas.amendment.repo

import com.constitutionatlas.amendment.api.AmendmentChangeDto
import com.constitutionatlas.amendment.api.AmendmentChangeWriteRequest
import com.constitutionatlas.amendment.api.AmendmentDocumentDto
import com.constitutionatlas.amendment.api.AmendmentDto
import com.constitutionatlas.amendment.api.AmendmentRevisionDto
import com.constitutionatlas.amendment.api.AmendmentUnitRefDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.util.UUID

// Callers: AmendmentService, AmendmentRevisionTest. Unique JDBC repo for amendment_db.
// Schema: V8 comment/documents/pins/review_status; no amendments.kind. User: "Work on Sprint 36"

data class DraftAmendmentInsert(
    val id: UUID,
    val constitutionId: UUID,
    val title: String,
    val comment: String,
)

data class RevisionInsert(
    val id: UUID,
    val amendmentId: UUID,
    val predecessorRevisionId: UUID?,
    val title: String,
    val comment: String,
    val documents: List<AmendmentDocumentDto> = emptyList(),
    val enactedOn: LocalDate?,
    val effectiveOn: LocalDate?,
    val sourceVersionId: UUID? = null,
    val targetVersionId: UUID? = null,
    val createdBy: UUID? = null,
)

data class AmendmentChangeInsert(
    val id: UUID,
    val sourceChangeId: UUID? = null,
    val revisionId: UUID,
    val articleId: UUID?,
    val articleNumber: String?,
    val changeType: String,
    val note: String?,
    val nodeId: UUID?,
    val changedOn: LocalDate?,
    val effectiveOn: LocalDate?,
    val amendingLawTitle: String?,
    val amendingLawCitation: String?,
    val beforeRef: AmendmentUnitRefDto? = null,
    val afterRef: AmendmentUnitRefDto? = null,
    val linkReviewReason: String? = null,
    val legacyLinkUnresolved: Boolean = false,
    val pendingAfterLogicalId: UUID? = null,
)

data class PublishedPinRow(
    val amendmentId: UUID,
    val reviewedSourceTipId: UUID?,
    val reviewedTargetTipId: UUID?,
)

private data class AmendmentRow(
    val dto: AmendmentDto,
    val revisionId: UUID,
)

@Repository
class AmendmentRepository(
    private val jdbc: JdbcTemplate,
    private val objectMapper: ObjectMapper,
) {
    /**
     * Checks whether the first revision specified a target version or contained a change with a logical
     * unit reference.
     */
    fun initialRevisionUsesSnapshotReview(amendmentId: UUID): Boolean = jdbc.query(
        """SELECT r.target_version_id IS NOT NULL OR EXISTS (
             SELECT 1 FROM amendment_changes c WHERE c.revision_id = r.id
               AND (c.before_logical_id IS NOT NULL OR c.after_logical_id IS NOT NULL OR c.draft_after_logical_id IS NOT NULL)
           ) FROM amendment_revisions r WHERE r.amendment_id = ? AND r.predecessor_revision_id IS NULL""",
        { rs, _ -> rs.getBoolean(1) },
        amendmentId,
    ).firstOrNull() ?: false

    /** Locks the amendment row for the rest of the transaction. */
    fun lockAmendment(id: UUID) {
        jdbc.query("SELECT id FROM amendments WHERE id = ? FOR UPDATE", { rs, _ -> rs.getObject(1, UUID::class.java) }, id)
    }

    /**
     * Lists published amendments targeting a version, falling back to legacy transitions and optionally
     * filtering the source version.
     */
    fun listForTargetVersion(targetVersionId: UUID, sourceVersionId: UUID? = null): List<AmendmentDto> {
        val sql = StringBuilder(
            """
            SELECT $AMENDMENT_COLUMNS,
                   a.published_revision_id AS revision_id
            FROM amendments a
            JOIN amendment_revisions r ON r.id = a.published_revision_id
            LEFT JOIN version_transitions t ON t.id = a.version_transition_id
            WHERE a.status = 'published'
              AND COALESCE(r.target_version_id, t.target_version_id) = ?
            """.trimIndent(),
        )
        if (sourceVersionId != null) {
            sql.append(" AND COALESCE(r.source_version_id, t.source_version_id) = ?")
        }
        sql.append(" ORDER BY r.enacted_on NULLS LAST, r.created_at")
        val amendments = if (sourceVersionId != null) {
            jdbc.query(sql.toString(), publicRowMapper, targetVersionId, sourceVersionId)
        } else {
            jdbc.query(sql.toString(), publicRowMapper, targetVersionId)
        }
        return amendments.map { it.dto.copy(changes = listChanges(it.revisionId)) }
    }

    /** Loads published amendment revisions and their changes in enactment order. */
    fun listPublishedForConstitution(constitutionId: UUID): List<AmendmentDto> {
        val amendments =
            jdbc.query(
                """
                SELECT $AMENDMENT_COLUMNS,
                       a.published_revision_id AS revision_id
                FROM amendments a
                JOIN amendment_revisions r ON r.id = a.published_revision_id
                LEFT JOIN version_transitions t ON t.id = a.version_transition_id
                WHERE a.constitution_id = ?
                  AND a.status = 'published'
                ORDER BY r.enacted_on NULLS LAST, r.created_at
                """.trimIndent(),
                publicRowMapper,
                constitutionId,
            )
        return amendments.map { it.dto.copy(changes = listChanges(it.revisionId)) }
    }

    /** Loads the current revision tips for staff, applying optional amendment and review status filters. */
    fun listStaffForConstitution(
        constitutionId: UUID,
        status: String? = null,
        reviewStatus: String? = null,
    ): List<AmendmentDto> {
        val sql = StringBuilder(
            """
            SELECT $AMENDMENT_COLUMNS,
                   r.id AS revision_id
            FROM amendments a
            JOIN amendment_revisions r ON r.amendment_id = a.id
              AND NOT EXISTS (
                SELECT 1 FROM amendment_revisions child
                WHERE child.predecessor_revision_id = r.id
              )
            LEFT JOIN version_transitions t ON t.id = a.version_transition_id
            WHERE a.constitution_id = ?
              AND a.status IN ('draft', 'published', 'withdrawn')
            """.trimIndent(),
        )
        val args = mutableListOf<Any>(constitutionId)
        if (status != null) {
            sql.append(" AND a.status = ?")
            args.add(status)
        }
        if (reviewStatus != null) {
            sql.append(" AND a.review_status = ?")
            args.add(reviewStatus)
        }
        sql.append(" ORDER BY r.enacted_on NULLS LAST, r.created_at")
        val amendments = jdbc.query(sql.toString(), staffRowMapper, *args.toTypedArray())
        return amendments.map { it.dto.copy(changes = listChanges(it.revisionId)) }
    }

    /** Loads the public projection and changes for the amendment's published revision. */
    fun getPublishedAmendment(id: UUID): AmendmentDto? {
        val row =
            jdbc.query(
                """
                SELECT $AMENDMENT_COLUMNS,
                       a.published_revision_id AS revision_id
                FROM amendments a
                JOIN amendment_revisions r ON r.id = a.published_revision_id
                LEFT JOIN version_transitions t ON t.id = a.version_transition_id
                WHERE a.id = ?
                  AND a.status = 'published'
                """.trimIndent(),
                publicRowMapper,
                id,
            ).firstOrNull() ?: return null
        return row.dto.copy(changes = listChanges(row.revisionId))
    }

    /**
     * Returns published amendments containing the requested article and includes only its matching change
     * rows.
     */
    fun listForArticle(constitutionId: UUID, articleNumber: String): List<AmendmentDto> {
        val number = articleNumber.trim()
        if (number.isEmpty()) {
            return emptyList()
        }
        val amendments =
            jdbc.query(
                """
                SELECT DISTINCT $AMENDMENT_COLUMNS,
                       a.published_revision_id AS revision_id
                FROM amendments a
                JOIN amendment_revisions r ON r.id = a.published_revision_id
                LEFT JOIN version_transitions t ON t.id = a.version_transition_id
                JOIN amendment_changes c ON c.revision_id = r.id
                WHERE a.constitution_id = ?
                  AND a.status = 'published'
                  AND lower(c.article_number) = lower(?)
                """.trimIndent(),
                publicRowMapper,
                constitutionId,
                number,
            )
        return amendments
            .map { row ->
                row.dto.copy(
                    changes =
                    listChanges(row.revisionId).filter { change ->
                        change.articleNumber.equals(number, ignoreCase = true)
                    },
                )
            }
            .sortedWith(
                compareBy(nullsLast()) { amendment ->
                    amendment.changes.mapNotNull { it.changedOn }.minOrNull()
                },
            )
    }

    /** Returns revisions in creation order with their predecessor, reviewed version pins and change rows. */
    fun listRevisions(amendmentId: UUID): List<AmendmentRevisionDto> {
        val revisions =
            jdbc.query(
                """
                SELECT id, predecessor_revision_id, created_by, created_at, title, comment, documents,
                       enacted_on, effective_on, source_version_id, target_version_id,
                       reviewed_source_tip_id, reviewed_target_tip_id
                FROM amendment_revisions
                WHERE amendment_id = ?
                ORDER BY created_at ASC
                """.trimIndent(),
                { rs, _ ->
                    AmendmentRevisionDto(
                        id = rs.getObject("id", UUID::class.java),
                        predecessorRevisionId = rs.getObject("predecessor_revision_id", UUID::class.java),
                        createdBy = rs.getObject("created_by", UUID::class.java),
                        createdAt = rs.getTimestamp("created_at").toInstant(),
                        title = rs.getString("title"),
                        comment = rs.getString("comment"),
                        documents = parseDocuments(rs.getString("documents")),
                        enactedOn = rs.getDate("enacted_on")?.toLocalDate(),
                        effectiveOn = rs.getDate("effective_on")?.toLocalDate(),
                        sourceVersionId = rs.getObject("source_version_id", UUID::class.java),
                        targetVersionId = rs.getObject("target_version_id", UUID::class.java),
                        changes = emptyList(),
                        reviewedSourceTipId = rs.getObject("reviewed_source_tip_id", UUID::class.java),
                        reviewedTargetTipId = rs.getObject("reviewed_target_tip_id", UUID::class.java),
                    )
                },
                amendmentId,
            )
        return revisions.map { revision -> revision.copy(changes = listChanges(revision.id)) }
    }

    /** Returns each published amendment's reviewed source and target version tips for status refreshes. */
    fun listPublishedPins(constitutionId: UUID): List<PublishedPinRow> =
        jdbc.query(
            """
            SELECT a.id, r.reviewed_source_tip_id, r.reviewed_target_tip_id
            FROM amendments a
            JOIN amendment_revisions r ON r.id = a.published_revision_id
            WHERE a.constitution_id = ?
              AND a.status = 'published'
            """.trimIndent(),
            { rs, _ ->
                PublishedPinRow(
                    amendmentId = rs.getObject("id", UUID::class.java),
                    reviewedSourceTipId = rs.getObject("reviewed_source_tip_id", UUID::class.java),
                    reviewedTargetTipId = rs.getObject("reviewed_target_tip_id", UUID::class.java),
                )
            },
            constitutionId,
        )

    /** Flags the supplied amendment IDs for review in one update. */
    fun markNeedsReview(amendmentIds: Collection<UUID>) {
        if (amendmentIds.isEmpty()) {
            return
        }
        val placeholders = amendmentIds.joinToString(",") { "?" }
        jdbc.update(
            "UPDATE amendments SET review_status = 'needs_review' WHERE id IN ($placeholders)",
            *amendmentIds.toTypedArray(),
        )
    }

    /** Checks whether an amendment with this ID exists in any publication state. */
    fun amendmentExists(id: UUID): Boolean =
        (
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM amendments WHERE id = ?",
                Int::class.java,
                id,
            ) ?: 0
            ) > 0

    /** Loads the stored publication state of an existing amendment. */
    fun getAmendmentStatus(id: UUID): String? =
        jdbc.queryForObject(
            "SELECT status FROM amendments WHERE id = ?",
            String::class.java,
            id,
        )

    /** Looks up the amendment's published revision pointer. */
    fun getPublishedRevisionId(id: UUID): UUID? =
        jdbc.queryForObject(
            "SELECT published_revision_id FROM amendments WHERE id = ?",
            UUID::class.java,
            id,
        )

    /** Finds the most recently created revision with no successor in the amendment chain. */
    fun findTipRevisionId(amendmentId: UUID): UUID? =
        jdbc.queryForObject(
            """
            SELECT r.id
            FROM amendment_revisions r
            WHERE r.amendment_id = ?
              AND NOT EXISTS (
                SELECT 1 FROM amendment_revisions child
                WHERE child.predecessor_revision_id = r.id
              )
            ORDER BY r.created_at DESC
            LIMIT 1
            """.trimIndent(),
            UUID::class.java,
            amendmentId,
        )

    /**
     * Loads the given amendment and revision IDs with the revision’s changes. The caller supplies the
     * matching pair and can omit staff fields.
     */
    fun getAmendmentDtoForRevision(amendmentId: UUID, revisionId: UUID, includeStaff: Boolean = true): AmendmentDto? {
        val row =
            jdbc.query(
                """
                SELECT $AMENDMENT_COLUMNS,
                       r.id AS revision_id
                FROM amendments a
                JOIN amendment_revisions r ON r.id = ?
                LEFT JOIN version_transitions t ON t.id = a.version_transition_id
                WHERE a.id = ?
                """.trimIndent(),
                if (includeStaff) staffRowMapper else publicRowMapper,
                revisionId,
                amendmentId,
            ).firstOrNull() ?: return null
        return row.dto.copy(changes = listChanges(revisionId))
    }

    /** Creates the amendment record in draft status before attaching its revision history. */
    fun insertDraftAmendment(row: DraftAmendmentInsert) {
        jdbc.update(
            """
            INSERT INTO amendments (
              id, constitution_id, version_transition_id, title, summary, status, review_status
            )
            VALUES (?, ?, NULL, ?, ?, 'draft', 'ok')
            """.trimIndent(),
            row.id,
            row.constitutionId,
            row.title,
            row.comment,
        )
    }

    /** Stores an amendment revision with its predecessor, author, documents and source and target versions. */
    fun insertRevision(row: RevisionInsert) {
        jdbc.update(
            """
            INSERT INTO amendment_revisions (
              id, amendment_id, predecessor_revision_id, title, comment, documents, enacted_on, effective_on,
              source_version_id, target_version_id, created_by,
              reviewed_source_tip_id, reviewed_target_tip_id
            )
            VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            row.id,
            row.amendmentId,
            row.predecessorRevisionId,
            row.title,
            row.comment,
            objectMapper.writeValueAsString(row.documents),
            row.enactedOn,
            row.effectiveOn,
            row.sourceVersionId,
            row.targetVersionId,
            row.createdBy,
            row.sourceVersionId,
            row.targetVersionId,
        )
    }

    /**
     * Persists all changes for a revision, assigning missing IDs and retaining unresolved or pending unit
     * links.
     */
    fun insertChanges(revisionId: UUID, changes: List<AmendmentChangeWriteRequest>) {
        changes.forEach { change ->
            insertChange(
                AmendmentChangeInsert(
                    id = change.id ?: UUID.randomUUID(),
                    sourceChangeId = change.sourceChangeId,
                    revisionId = revisionId,
                    articleId = change.articleId,
                    articleNumber = change.articleNumber,
                    changeType = change.changeType,
                    note = change.note,
                    nodeId = change.nodeId,
                    changedOn = change.changedOn,
                    effectiveOn = change.effectiveOn,
                    amendingLawTitle = change.amendingLawTitle,
                    amendingLawCitation = change.amendingLawCitation,
                    beforeRef = change.beforeRef,
                    afterRef = change.afterRef,
                    linkReviewReason = change.linkReviewReason,
                    legacyLinkUnresolved = change.nodeId != null && change.beforeRef == null && change.afterRef == null && change.pendingAfterLogicalId == null,
                    pendingAfterLogicalId = change.pendingAfterLogicalId ?: change.afterRef?.takeIf { it.versionId == null }?.logicalId,
                ),
            )
        }
    }

    /** Stores a single change with its legal dates, law citation and before and after unit references. */
    fun insertChange(row: AmendmentChangeInsert) {
        jdbc.update(
            """
            INSERT INTO amendment_changes (
              id, source_change_id, revision_id, article_id, article_number, change_type, note,
              node_id, changed_on, effective_on, amending_law_title, amending_law_citation,
              link_review_reason,
              legacy_link_unresolved,
              draft_after_logical_id,
              before_version_id, before_logical_id, before_occurrence_id, before_root_occurrence_id, before_revision_id, before_unit_kind,
              after_version_id, after_logical_id, after_occurrence_id, after_root_occurrence_id, after_revision_id, after_unit_kind
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            row.id,
            row.sourceChangeId,
            row.revisionId,
            row.articleId,
            row.articleNumber,
            row.changeType,
            row.note,
            row.nodeId,
            row.changedOn,
            row.effectiveOn,
            row.amendingLawTitle,
            row.amendingLawCitation,
            row.linkReviewReason,
            row.legacyLinkUnresolved,
            row.pendingAfterLogicalId,
            row.beforeRef?.versionId,
            row.beforeRef?.logicalId,
            row.beforeRef?.occurrenceId,
            row.beforeRef?.rootOccurrenceId,
            row.beforeRef?.revisionId,
            row.beforeRef?.unitKind,
            row.afterRef?.versionId,
            row.afterRef?.logicalId,
            row.afterRef?.occurrenceId,
            row.afterRef?.rootOccurrenceId,
            row.afterRef?.revisionId,
            row.afterRef?.unitKind,
        )
    }

    /**
     * Advances the published revision pointer and resets review status for first publication or a change
     * in reviewed tips.
     */
    fun publishAmendment(amendmentId: UUID, revisionId: UUID) {
        val previousPublishedId = getPublishedRevisionId(amendmentId)
        markRevisionPublished(amendmentId, revisionId)
        if (previousPublishedId == null) {
            jdbc.update(
                """
                UPDATE amendments
                SET status = 'published', published_revision_id = ?, review_status = 'ok'
                WHERE id = ?
                """.trimIndent(),
                revisionId,
                amendmentId,
            )
            return
        }
        jdbc.update(
            """
            UPDATE amendments
            SET status = 'published',
                published_revision_id = ?,
                review_status = CASE
                  WHEN EXISTS (
                    SELECT 1
                    FROM amendment_revisions neu
                    JOIN amendment_revisions old ON old.id = ?
                    WHERE neu.id = ?
                      AND (
                        old.reviewed_source_tip_id IS DISTINCT FROM neu.reviewed_source_tip_id
                        OR old.reviewed_target_tip_id IS DISTINCT FROM neu.reviewed_target_tip_id
                      )
                  ) THEN 'ok'
                  ELSE review_status
                END
            WHERE id = ?
            """.trimIndent(),
            revisionId,
            previousPublishedId,
            revisionId,
            amendmentId,
        )
    }

    /** Clears published-tip flags and marks the amendment withdrawn while retaining its revisions. */
    fun withdrawAmendment(amendmentId: UUID) {
        jdbc.update(
            """
            UPDATE amendment_revisions SET is_published_tip = false WHERE amendment_id = ?
            """.trimIndent(),
            amendmentId,
        )
        jdbc.update(
            """
            UPDATE amendments SET status = 'withdrawn' WHERE id = ?
            """.trimIndent(),
            amendmentId,
        )
    }

    /**
     * Marks only the specified revision as the published tip and records the versions its quotes were
     * reviewed against.
     */
    private fun markRevisionPublished(amendmentId: UUID, revisionId: UUID) {
        jdbc.update(
            """
            UPDATE amendment_revisions SET is_published_tip = false WHERE amendment_id = ?
            """.trimIndent(),
            amendmentId,
        )
        jdbc.update(
            """
            UPDATE amendment_revisions
            SET is_published_tip = true,
                reviewed_source_tip_id = source_version_id,
                reviewed_target_tip_id = target_version_id
            WHERE id = ?
            """.trimIndent(),
            revisionId,
        )
    }

    private val publicRowMapper = org.springframework.jdbc.core.RowMapper { rs, _ ->
        mapAmendmentRow(rs, includeStaff = false)
    }

    private val staffRowMapper = org.springframework.jdbc.core.RowMapper { rs, _ ->
        mapAmendmentRow(rs, includeStaff = true)
    }

    /** Maps the amendment header and includes review status and version pins for staff. The caller loads its changes. */
    private fun mapAmendmentRow(rs: java.sql.ResultSet, includeStaff: Boolean): AmendmentRow {
        val documents = parseDocuments(rs.getString("documents"))
        return AmendmentRow(
            dto =
            AmendmentDto(
                id = rs.getObject("id", UUID::class.java),
                constitutionId = rs.getObject("constitution_id", UUID::class.java),
                status = rs.getString("status"),
                transitionId = rs.getObject("transition_id", UUID::class.java),
                title = rs.getString("title"),
                comment = rs.getString("comment"),
                documents = documents,
                enactedOn = rs.getDate("enacted_on")?.toLocalDate(),
                effectiveOn = rs.getDate("effective_on")?.toLocalDate(),
                sourceVersionId = rs.getObject("source_version_id", UUID::class.java),
                targetVersionId = rs.getObject("target_version_id", UUID::class.java),
                publishedRevisionId = rs.getObject("published_revision_id", UUID::class.java),
                revisionId = if (includeStaff) rs.getObject("revision_id", UUID::class.java) else null,
                changes = emptyList(),
                reviewStatus = if (includeStaff) rs.getString("review_status") else null,
                reviewedSourceTipId =
                if (includeStaff) rs.getObject("reviewed_source_tip_id", UUID::class.java) else null,
                reviewedTargetTipId =
                if (includeStaff) rs.getObject("reviewed_target_tip_id", UUID::class.java) else null,
            ),
            revisionId = rs.getObject("revision_id", UUID::class.java),
        )
    }

    /** Deserializes the revision's document references, treating a missing or empty list as no documents. */
    private fun parseDocuments(raw: String?): List<AmendmentDocumentDto> {
        if (raw.isNullOrBlank() || raw == "[]") {
            return emptyList()
        }
        return objectMapper.readValue(raw, DOCUMENT_LIST)
    }

    /**
     * Loads the revision's change rows with structured unit references in article-number and change-type
     * order.
     */
    private fun listChanges(revisionId: UUID): List<AmendmentChangeDto> =
        jdbc.query(
            """
            SELECT id, source_change_id, article_id, article_number, change_type, note,
                   node_id, changed_on, effective_on, amending_law_citation_id,
                   amending_law_title, amending_law_citation,
                   link_review_reason,
                   legacy_link_unresolved,
                   draft_after_logical_id,
                   before_version_id, before_logical_id, before_occurrence_id, before_root_occurrence_id, before_revision_id, before_unit_kind,
                   after_version_id, after_logical_id, after_occurrence_id, after_root_occurrence_id, after_revision_id, after_unit_kind
            FROM amendment_changes
            WHERE revision_id = ?
            ORDER BY article_number NULLS LAST, change_type
            """.trimIndent(),
            { rs, _ ->
                AmendmentChangeDto(
                    id = rs.getObject("id", UUID::class.java),
                    sourceChangeId = rs.getObject("source_change_id", UUID::class.java),
                    articleId = rs.getObject("article_id", UUID::class.java),
                    articleNumber = rs.getString("article_number"),
                    changeType = rs.getString("change_type"),
                    note = rs.getString("note"),
                    nodeId = rs.getObject("node_id", UUID::class.java),
                    changedOn = rs.getDate("changed_on")?.toLocalDate(),
                    effectiveOn = rs.getDate("effective_on")?.toLocalDate(),
                    amendingLawCitationId = rs.getObject("amending_law_citation_id", UUID::class.java),
                    amendingLawTitle = rs.getString("amending_law_title"),
                    amendingLawCitation = rs.getString("amending_law_citation"),
                    beforeRef = readUnitRef(rs, "before"),
                    afterRef = readUnitRef(rs, "after"),
                    linkReviewReason = rs.getString("link_review_reason"),
                    legacyLinkUnresolved = rs.getBoolean("legacy_link_unresolved"),
                    pendingAfterLogicalId = rs.getObject("draft_after_logical_id", UUID::class.java),
                )
            },
            revisionId,
        )

    /**
     * Reconstructs a before or after reference only when its version, occurrence and root occurrence IDs
     * are present.
     */
    private fun readUnitRef(rs: java.sql.ResultSet, side: String): AmendmentUnitRefDto? {
        val versionId = rs.getObject("${side}_version_id", UUID::class.java) ?: return null
        val occurrenceId = rs.getObject("${side}_occurrence_id", UUID::class.java) ?: return null
        val rootOccurrenceId = rs.getObject("${side}_root_occurrence_id", UUID::class.java) ?: return null
        return AmendmentUnitRefDto(
            versionId = versionId,
            logicalId = rs.getObject("${side}_logical_id", UUID::class.java),
            occurrenceId = occurrenceId,
            rootOccurrenceId = rootOccurrenceId,
            revisionId = rs.getObject("${side}_revision_id", UUID::class.java),
            unitKind = rs.getString("${side}_unit_kind"),
            articleNumber = rs.getString("article_number"),
        )
    }

    companion object {
        private val DOCUMENT_LIST = object : TypeReference<List<AmendmentDocumentDto>>() {}

        private const val AMENDMENT_COLUMNS = """
            a.id, a.constitution_id, a.status, a.review_status, a.published_revision_id AS published_revision_id,
            t.id AS transition_id, r.title, r.comment, r.documents, r.enacted_on, r.effective_on,
            COALESCE(r.source_version_id, t.source_version_id) AS source_version_id,
            COALESCE(r.target_version_id, t.target_version_id) AS target_version_id,
            r.reviewed_source_tip_id, r.reviewed_target_tip_id
        """
    }
}
