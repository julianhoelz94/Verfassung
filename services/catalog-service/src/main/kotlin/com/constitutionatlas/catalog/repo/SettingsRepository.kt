package com.constitutionatlas.catalog.repo

import com.constitutionatlas.catalog.api.ContentOutlineDto
import com.constitutionatlas.catalog.api.SettingsRevision
import com.constitutionatlas.platform.NotFoundException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@Repository
class SettingsRepository(private val jdbc: JdbcTemplate, private val mapper: ObjectMapper) {
    /** Reads the constitution's current settings revision, optionally locking the constitution row for a write. */
    fun currentId(constitutionId: UUID, lock: Boolean = false): UUID? =
        jdbc.query(
            "SELECT settings_revision_id FROM constitutions WHERE id = ?" + if (lock) " FOR UPDATE" else "",
            { rs, _ -> rs.getObject("settings_revision_id", UUID::class.java) },
            constitutionId,
        ).firstOrNull()

    /** Loads an outline revision for its constitution, restoring the first-kind root convention for older revisions. */
    fun find(constitutionId: UUID, revisionId: UUID): SettingsRevision =
        jdbc.query(
            "SELECT id, predecessor_id, outline::text FROM constitution_settings_revisions WHERE constitution_id = ? AND id = ?",
            { rs, _ ->
                SettingsRevision(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("predecessor_id", UUID::class.java),
                    mapper.readValue(rs.getString("outline"), ContentOutlineDto::class.java).let { outline ->
                        // Revisions written before root kinds existed used the first kind as the sole root.
                        if (outline.kinds.any { it.root }) {
                            outline
                        } else {
                            outline.copy(
                                kinds = outline.kinds.mapIndexed { index, kind -> kind.copy(root = index == 0) },
                            )
                        }
                    },
                )
            },
            constitutionId,
            revisionId,
        ).firstOrNull() ?: throw NotFoundException("Unknown settings revision '$revisionId'")

    /** Appends an outline revision under the locked current revision and advances the constitution's settings pointer. */
    fun append(constitutionId: UUID, outline: ContentOutlineDto): UUID {
        val predecessor = currentId(constitutionId, lock = true)
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO constitution_settings_revisions(id, constitution_id, predecessor_id, outline) VALUES (?, ?, ?, ?::jsonb)",
            id,
            constitutionId,
            predecessor,
            mapper.writeValueAsString(outline),
        )
        jdbc.update("UPDATE constitutions SET settings_revision_id = ? WHERE id = ?", id, constitutionId)
        return id
    }

    /** Pins an explicit revision, falling back first to the predecessor version and then to the constitution's current settings. */
    fun pin(versionId: UUID, constitutionId: UUID, predecessorVersionId: UUID?, explicitRevisionId: UUID? = null) {
        val inherited = predecessorVersionId?.let {
            jdbc.query(
                "SELECT structural_settings_revision_id FROM constitution_versions WHERE id = ?",
                { rs, _ -> rs.getObject("structural_settings_revision_id", UUID::class.java) },
                it,
            ).firstOrNull()
        }
        jdbc.update(
            "UPDATE constitution_versions SET structural_settings_revision_id = ? WHERE id = ?",
            explicitRevisionId ?: inherited ?: currentId(constitutionId),
            versionId,
        )
    }

    /** Loads the settings revision referenced by a version's structural settings pin. */
    fun forVersion(versionId: UUID): SettingsRevision =
        jdbc.query(
            "SELECT constitution_id, structural_settings_revision_id FROM constitution_versions WHERE id = ?",
            { rs, _ -> rs.getObject("constitution_id", UUID::class.java) to rs.getObject("structural_settings_revision_id", UUID::class.java) },
            versionId,
        ).firstOrNull()?.let { (constitution, revision) -> find(constitution, revision) }
            ?: throw NotFoundException("Unknown version '$versionId'")
}
