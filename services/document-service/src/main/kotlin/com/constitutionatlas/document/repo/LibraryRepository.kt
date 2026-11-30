package com.constitutionatlas.document.repo

import com.constitutionatlas.document.api.DocumentDto
import com.constitutionatlas.document.api.DocumentFolderDto
import com.constitutionatlas.document.api.DocumentPageDto
import com.constitutionatlas.document.api.DocumentTagDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class LibraryRepository(private val jdbc: JdbcTemplate, private val documents: DocumentRepository) {
    /** Returns a sorted page of matching current documents and the total count under the same filters. */
    fun search(q: String?, folderId: UUID?, tagId: UUID?, status: String, offset: Int, limit: Int, sort: String, kind: String? = null): DocumentPageDto {
        val (where, args) = filters(q, folderId, tagId, status, kind)
        val from = "FROM documents d JOIN document_revisions r ON r.document_id = d.id AND r.revision = d.current_revision $where"
        val total = jdbc.queryForObject("SELECT count(*) $from", Int::class.java, *args.toTypedArray()) ?: 0
        val order = when (sort) {
            "title" -> "lower(r.title), d.id"
            "key" -> "lower(d.citation_key), d.id"
            "year" -> "r.bibliography->>'issued' DESC NULLS LAST, lower(r.title), d.id"
            else -> "d.created_at DESC, d.id"
        }
        val ids = jdbc.query("SELECT d.id $from ORDER BY $order LIMIT ? OFFSET ?", { rs, _ -> rs.getObject(1, UUID::class.java) }, *(args + listOf(limit, offset)).toTypedArray())
        return DocumentPageDto(ids.mapNotNull { documents.get(it) }, total, offset, limit)
    }

    /** Lists all active documents in citation-key order, optionally limited to a folder's tag. */
    fun all(folderId: UUID?): List<DocumentDto> {
        val (where, args) = filters(null, folderId, null, "active")
        return jdbc.query(
            "SELECT d.id FROM documents d JOIN document_revisions r ON r.document_id = d.id AND r.revision = d.current_revision $where ORDER BY lower(d.citation_key), d.id",
            { rs, _ -> rs.getObject(1, UUID::class.java) },
            *args.toTypedArray(),
        ).mapNotNull { documents.get(it) }
    }

    /**
     * Builds a parameterized filter shared by library queries, including folder membership, image files and
     * citation aliases.
     */
    private fun filters(q: String?, folderId: UUID?, tagId: UUID?, status: String, kind: String? = null): Pair<String, MutableList<Any>> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<Any>()
        if (status != "all") {
            clauses += "d.status = ?"
            args += status
        }
        if (folderId != null) {
            clauses += "EXISTS (SELECT 1 FROM document_tag_memberships m JOIN document_folders f ON f.tag_id = m.tag_id WHERE m.document_id = d.id AND f.id = ?)"
            args += folderId
        }
        if (tagId != null) {
            clauses += "EXISTS (SELECT 1 FROM document_tag_memberships m WHERE m.document_id = d.id AND m.tag_id = ?)"
            args += tagId
        }
        if (kind == "image") clauses += "r.content_type IN ('image/jpeg','image/png','image/gif','image/webp','image/avif') AND r.file_name IS NOT NULL"
        val term = q?.trim().orEmpty()
        if (term.isNotEmpty()) {
            clauses += """(r.title ILIKE ? OR d.citation_key ILIKE ? OR r.bibliography::text ILIKE ?
                OR EXISTS (SELECT 1 FROM document_keys k WHERE k.document_id = d.id AND k.normalized_key = lower(?))
                OR EXISTS (SELECT 1 FROM document_tag_memberships m JOIN document_tags t ON t.id = m.tag_id WHERE m.document_id = d.id AND t.name ILIKE ?))"""
            args.addAll(listOf("%$term%", "%$term%", "%$term%", term, "%$term%"))
        }
        return (if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")) to args
    }

    /** Lists folders and their membership tag IDs in case-insensitive name order. */
    fun folders(): List<DocumentFolderDto> = jdbc.query(
        "SELECT id, name, tag_id FROM document_folders ORDER BY lower(name), id",
        { rs, _ -> DocumentFolderDto(rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getObject("tag_id", UUID::class.java)) },
    )

    /** Looks up a folder with its membership tag or returns null. */
    fun folder(id: UUID): DocumentFolderDto? = jdbc.query(
        "SELECT id, name, tag_id FROM document_folders WHERE id = ?",
        { rs, _ -> DocumentFolderDto(rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getObject("tag_id", UUID::class.java)) },
        id,
    ).firstOrNull()

    /** Lists all tags in case-insensitive name order. */
    fun tags(): List<DocumentTagDto> = jdbc.query(
        "SELECT id, name FROM document_tags ORDER BY lower(name), id",
        { rs, _ -> DocumentTagDto(rs.getObject("id", UUID::class.java), rs.getString("name")) },
    )

    /** Looks up a tag by ID or returns null. */
    fun tag(id: UUID): DocumentTagDto? = jdbc.query(
        "SELECT id, name FROM document_tags WHERE id = ?",
        { rs, _ -> DocumentTagDto(rs.getObject("id", UUID::class.java), rs.getString("name")) },
        id,
    ).firstOrNull()

    /** Creates a tag or returns the existing tag with the same case-insensitive name. */
    fun createTag(name: String, actorId: UUID): DocumentTagDto {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO document_tags (id, name, created_by) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", id, name, actorId)
        return jdbc.query(
            "SELECT id, name FROM document_tags WHERE lower(name) = lower(?)",
            { rs, _ -> DocumentTagDto(rs.getObject("id", UUID::class.java), rs.getString("name")) },
            name,
        ).first()
    }

    /** Changes a tag's display name and reports whether the tag exists. */
    fun renameTag(id: UUID, name: String): Boolean = jdbc.update("UPDATE document_tags SET name = ? WHERE id = ?", name, id) == 1

    /** Creates a folder whose document membership is determined by the supplied tag. */
    fun createFolder(name: String, tagId: UUID, actorId: UUID): DocumentFolderDto {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO document_folders (id, name, tag_id, created_by) VALUES (?, ?, ?, ?)", id, name, tagId, actorId)
        return DocumentFolderDto(id, name, tagId)
    }

    /** Changes the folder's display name and reports whether the folder exists. */
    fun renameFolder(id: UUID, name: String): Boolean = jdbc.update("UPDATE document_folders SET name = ? WHERE id = ?", name, id) == 1

    /** Deletes the folder row and reports whether it existed. */
    fun deleteFolder(id: UUID): Boolean = jdbc.update("DELETE FROM document_folders WHERE id = ?", id) == 1

    /** Adds the tag to a document and returns false if the membership already exists. */
    fun addTag(documentId: UUID, tagId: UUID, actorId: UUID): Boolean = jdbc.update(
        "INSERT INTO document_tag_memberships (document_id, tag_id, created_by) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
        documentId,
        tagId,
        actorId,
    ) == 1

    /** Removes the document's tag membership and reports whether it existed. */
    fun removeTag(documentId: UUID, tagId: UUID): Boolean = jdbc.update("DELETE FROM document_tag_memberships WHERE document_id = ? AND tag_id = ?", documentId, tagId) == 1
}
