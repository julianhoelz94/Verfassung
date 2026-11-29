package com.constitutionatlas.catalog.repo

import com.constitutionatlas.catalog.api.WikiCitation
import com.constitutionatlas.catalog.api.WikiImage
import com.constitutionatlas.catalog.api.WikiPageRevision
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@Repository
class WikiRepository(private val jdbc: JdbcTemplate, private val mapper: ObjectMapper) {
    /** Checks for a matching country, constitution or jurisdiction and rejects unsupported Wiki target types. */
    fun targetExists(targetType: String, targetId: UUID): Boolean {
        val table = when (targetType) {
            "country" -> "countries"
            "constitution" -> "constitutions"
            "jurisdiction" -> "jurisdictions"
            else -> throw IllegalArgumentException("Invalid wiki target type")
        }
        return (jdbc.queryForObject("SELECT COUNT(*) FROM $table WHERE id = ?", Int::class.java, targetId) ?: 0) > 0
    }

    /** Finds the Wiki page keyed by the target's type and ID. */
    fun pageId(targetType: String, targetId: UUID): UUID? =
        jdbc.query(
            "SELECT id FROM wiki_pages WHERE target_type = ? AND target_id = ?",
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            targetType,
            targetId,
        ).firstOrNull()

    /** Returns the target's Wiki page ID, creating the page if a concurrent writer has not already created it. */
    fun ensurePage(targetType: String, targetId: UUID): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO wiki_pages (id, target_type, target_id) VALUES (?, ?, ?) ON CONFLICT (target_type, target_id) DO NOTHING",
            id,
            targetType,
            targetId,
        )
        return pageId(targetType, targetId)!!
    }

    /** Locks the Wiki page row for revision changes in the current transaction. */
    fun lockPage(pageId: UUID) {
        jdbc.query("SELECT id FROM wiki_pages WHERE id = ? FOR UPDATE", { rs, _ -> rs.getObject("id", UUID::class.java) }, pageId)
    }

    /** Loads the revision selected by the page's current publication pointer. */
    fun published(targetType: String, targetId: UUID): WikiPageRevision? =
        jdbc.query(
            """
            SELECT r.id, p.target_type, p.target_id, r.predecessor_id, r.summary, r.body, r.images, r.source_urls, r.citations, r.body_document, r.created_at, r.created_by, r.published_at
            FROM wiki_pages p
            JOIN wiki_page_revisions r ON r.id = p.published_revision_id
            WHERE p.target_type = ? AND p.target_id = ?
            """.trimIndent(),
            rowMapper,
            targetType,
            targetId,
        ).firstOrNull()

    /** Returns the newest revision of the target page regardless of publication state. */
    fun latest(targetType: String, targetId: UUID): WikiPageRevision? =
        jdbc.query(
            """
            SELECT r.id, p.target_type, p.target_id, r.predecessor_id, r.summary, r.body, r.images, r.source_urls, r.citations, r.body_document, r.created_at, r.created_by, r.published_at
            FROM wiki_pages p
            JOIN wiki_page_revisions r ON r.page_id = p.id
            WHERE p.target_type = ? AND p.target_id = ?
            ORDER BY r.created_at DESC, r.id DESC
            LIMIT 1
            """.trimIndent(),
            rowMapper,
            targetType,
            targetId,
        ).firstOrNull()

    /** Looks up a revision only within the page belonging to the supplied target. */
    fun revision(targetType: String, targetId: UUID, revisionId: UUID): WikiPageRevision? =
        jdbc.query(
            """
            SELECT r.id, p.target_type, p.target_id, r.predecessor_id, r.summary, r.body, r.images, r.source_urls, r.citations, r.body_document, r.created_at, r.created_by, r.published_at
            FROM wiki_pages p
            JOIN wiki_page_revisions r ON r.page_id = p.id
            WHERE p.target_type = ? AND p.target_id = ? AND r.id = ?
            """.trimIndent(),
            rowMapper,
            targetType,
            targetId,
            revisionId,
        ).firstOrNull()

    /** Returns a specific revision of the target if it has a publication timestamp. */
    fun publishedRevision(targetType: String, targetId: UUID, revisionId: UUID): WikiPageRevision? =
        jdbc.query(
            """
            SELECT r.id, p.target_type, p.target_id, r.predecessor_id, r.summary, r.body, r.images, r.source_urls, r.citations, r.body_document, r.created_at, r.created_by, r.published_at
            FROM wiki_pages p
            JOIN wiki_page_revisions r ON r.page_id = p.id
            WHERE p.target_type = ? AND p.target_id = ? AND r.id = ? AND r.published_at IS NOT NULL
            """.trimIndent(),
            rowMapper,
            targetType,
            targetId,
            revisionId,
        ).firstOrNull()

    /** Pages through the target's revisions, newest first, using the revision ID to break timestamp ties. */
    fun history(targetType: String, targetId: UUID, limit: Int, offset: Int): List<WikiPageRevision> =
        jdbc.query(
            """
            SELECT r.id, p.target_type, p.target_id, r.predecessor_id, r.summary, r.body, r.images, r.source_urls, r.citations, r.body_document, r.created_at, r.created_by, r.published_at
            FROM wiki_pages p
            JOIN wiki_page_revisions r ON r.page_id = p.id
            WHERE p.target_type = ? AND p.target_id = ?
            ORDER BY r.created_at DESC, r.id DESC
            LIMIT ? OFFSET ?
            """.trimIndent(),
            rowMapper,
            targetType,
            targetId,
            limit,
            offset,
        )

    /** Stores a predecessor-linked revision with its images and citation manifest, using the operation ID when supplied. */
    fun append(pageId: UUID, predecessorId: UUID?, summary: String, body: String, images: List<WikiImage>, sourceUrls: List<String>, actorId: UUID, citations: List<WikiCitation> = emptyList(), operationId: UUID? = null, bodyDocument: JsonNode? = null): UUID {
        val id = operationId ?: UUID.randomUUID()
        jdbc.update(
            "INSERT INTO wiki_page_revisions (id, page_id, predecessor_id, summary, body, images, source_urls, created_by, citations, body_document) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?::jsonb, ?::jsonb)",
            id,
            pageId,
            predecessorId,
            summary,
            body,
            mapper.writeValueAsString(images),
            mapper.writeValueAsString(sourceUrls),
            actorId,
            mapper.writeValueAsString(citations),
            bodyDocument?.let { mapper.writeValueAsString(it) },
        )
        return id
    }

    /** Points the page at the chosen revision and preserves that revision's first publication time. */
    fun publish(pageId: UUID, revisionId: UUID) {
        jdbc.update("UPDATE wiki_page_revisions SET published_at = COALESCE(published_at, NOW()) WHERE id = ? AND page_id = ?", revisionId, pageId)
        jdbc.update("UPDATE wiki_pages SET published_revision_id = ? WHERE id = ?", revisionId, pageId)
    }

    private val rowMapper = org.springframework.jdbc.core.RowMapper<WikiPageRevision> { rs, _ ->
        WikiPageRevision(
            rs.getObject("id", UUID::class.java),
            rs.getString("target_type"),
            rs.getObject("target_id", UUID::class.java),
            rs.getObject("predecessor_id", UUID::class.java),
            rs.getString("summary"),
            rs.getString("body"),
            mapper.readValue(rs.getString("images"), object : TypeReference<List<WikiImage>>() {}),
            mapper.readValue(rs.getString("source_urls"), object : TypeReference<List<String>>() {}),
            rs.getTimestamp("created_at").toInstant().atOffset(java.time.ZoneOffset.UTC),
            rs.getObject("created_by", UUID::class.java),
            rs.getTimestamp("published_at")?.toInstant()?.atOffset(java.time.ZoneOffset.UTC),
            mapper.readValue(rs.getString("citations"), object : TypeReference<List<WikiCitation>>() {}),
            rs.getString("body_document")?.let { mapper.readTree(it) },
        )
    }
}
