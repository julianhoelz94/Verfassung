package com.constitutionatlas.editor.repo

import com.constitutionatlas.editor.api.SourceEvidenceDecisionDto
import com.constitutionatlas.editor.api.SourceEvidenceRevisionDto
import com.constitutionatlas.platform.SourceEvidence
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@Repository
class SourceEvidenceRepository(private val jdbc: JdbcTemplate, private val mapper: ObjectMapper) {
    /** Lists the session's source evidence revisions newest first. */
    fun revisions(session: UUID): List<SourceEvidenceRevisionDto> = jdbc.query(
        "SELECT * FROM source_evidence_revisions WHERE session_id = ? ORDER BY revision DESC",
        { rs, _ ->
            SourceEvidenceRevisionDto(
                rs.getObject("id", UUID::class.java),
                rs.getInt("revision"),
                rs.getString("original")?.let { mapper.readValue(it, SourceEvidence::class.java) },
                mapper.readValue(rs.getString("evidence"), SourceEvidence::class.java),
                rs.getString("reason"),
                rs.getObject("actor_id", UUID::class.java),
                rs.getString("actor_email"),
                rs.getTimestamp("created_at").toInstant(),
            )
        },
        session,
    )

    /** Reads the newest evidence revision or null when none has been saved. */
    fun latest(session: UUID): SourceEvidenceRevisionDto? = revisions(session).firstOrNull()

    /** Appends the original and revised evidence with the editor's identity and change reason. */
    fun save(session: UUID, revision: Int, original: SourceEvidence?, evidence: SourceEvidence, reason: String, actor: UUID, email: String) {
        jdbc.update(
            "INSERT INTO source_evidence_revisions(id, session_id, revision, original, evidence, reason, actor_id, actor_email) VALUES (?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?)",
            UUID.randomUUID(),
            session,
            revision,
            original?.let(mapper::writeValueAsString),
            mapper.writeValueAsString(evidence),
            reason,
            actor,
            email,
        )
    }

    /** Attaches the review action, actor and optional reason to the latest evidence revision. */
    fun recordDecision(session: UUID, action: String, actor: UUID, email: String, reason: String? = null) {
        val current = latest(session) ?: return
        jdbc.update(
            "INSERT INTO source_evidence_decisions(id, revision_id, action, actor_id, actor_email, reason) VALUES (?, ?, ?, ?, ?, ?)",
            UUID.randomUUID(),
            current.id,
            action,
            actor,
            email,
            reason,
        )
    }

    /** Returns the session's evidence review decisions in recorded sequence. */
    fun decisions(session: UUID): List<SourceEvidenceDecisionDto> = jdbc.query(
        """SELECT d.*, r.revision FROM source_evidence_decisions d JOIN source_evidence_revisions r ON r.id = d.revision_id
           WHERE r.session_id = ? ORDER BY d.sequence""",
        { rs, _ ->
            SourceEvidenceDecisionDto(
                rs.getObject("id", UUID::class.java),
                rs.getInt("revision"),
                rs.getString("action"),
                rs.getObject("actor_id", UUID::class.java),
                rs.getString("actor_email"),
                rs.getString("reason"),
                rs.getTimestamp("created_at").toInstant(),
            )
        },
        session,
    )
}
