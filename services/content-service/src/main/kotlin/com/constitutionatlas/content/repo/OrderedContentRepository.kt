package com.constitutionatlas.content.repo

import com.constitutionatlas.content.api.OrderedEntry
import com.constitutionatlas.content.api.OrderedNode
import com.constitutionatlas.content.api.OrderedSnapshot
import com.constitutionatlas.platform.NotFoundException
import com.constitutionatlas.platform.OrderedRichContent
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

@Repository
class OrderedContentRepository(private val jdbc: JdbcTemplate, private val mapper: ObjectMapper) {
    /** Tests whether a snapshot metadata row exists for the version. */
    fun exists(version: UUID): Boolean = jdbc.queryForObject("SELECT COUNT(*) FROM content_snapshots WHERE version_id = ?", Int::class.java, version)!! > 0

    /** Marks a node revision sealed after its ordered entries have been inserted. */
    fun seal(revision: UUID) {
        jdbc.update("UPDATE content_node_revisions SET sealed = TRUE WHERE id = ? AND NOT sealed", revision)
    }

    /** Tests whether ordered revisions are the authoritative content for the version. */
    fun canonical(versionId: UUID): Boolean = jdbc.query(
        "SELECT canonical FROM content_snapshots WHERE version_id = ?",
        { rs, _ -> rs.getBoolean(1) },
        versionId,
    ).firstOrNull() ?: false

    /** Marks the legacy snapshot projection for regeneration on the next read. */
    fun invalidateLegacy(versionId: UUID) {
        jdbc.update("UPDATE content_snapshots SET legacy_dirty = TRUE WHERE version_id = ?", versionId)
    }

    /** Creates the snapshot row if needed, locks it for the transaction and returns the current generation. */
    fun lock(versionId: UUID): Long {
        jdbc.update("INSERT INTO content_snapshots(version_id, legacy_dirty) VALUES (?, TRUE) ON CONFLICT DO NOTHING", versionId)
        return jdbc.queryForObject("SELECT generation FROM content_snapshots WHERE version_id = ? FOR UPDATE", Long::class.java, versionId)!!
    }

    /**
     * Rebuilds a dirty legacy projection under the snapshot lock. It writes and seals revisions in stored
     * order, preserves legacy node occurrence IDs and leaves canonical snapshots alone.
     */
    fun refreshLegacy(versionId: UUID) {
        lock(versionId)
        val dirty = jdbc.queryForObject("SELECT legacy_dirty FROM content_snapshots WHERE version_id = ?", Boolean::class.java, versionId)!!
        if (!dirty || canonical(versionId)) return
        val nodes = jdbc.query(
            "SELECT id, parent_id, kind, COALESCE(label, number) AS label, title, body, predecessor_id FROM content_nodes WHERE version_id = ? ORDER BY sort_order, id",
            { rs, _ -> LegacyNode(rs.getObject("id", UUID::class.java), rs.getObject("parent_id", UUID::class.java), rs.getString("kind"), rs.getString("label"), rs.getString("title"), rs.getString("body"), rs.getObject("predecessor_id", UUID::class.java)) },
            versionId,
        )
        if (nodes.isEmpty() && snapshot(versionId).generation == 0L) {
            jdbc.update("UPDATE content_snapshots SET legacy_dirty = FALSE WHERE version_id = ?", versionId)
            return
        }
        val revisions = nodes.associate { it.id to UUID.randomUUID() }
        val logicalIds = nodes.associate { node ->
            node.id to (
                node.predecessorId?.let { predecessor ->
                    jdbc.query("SELECT logical_id FROM content_occurrences WHERE id = ?", { rs, _ -> rs.getObject(1, UUID::class.java) }, predecessor).firstOrNull()
                } ?: node.id
                )
        }
        nodes.forEach { node ->
            insertNode(
                revisions.getValue(node.id),
                logicalIds.getValue(node.id),
                versionId,
                null,
                node.kind,
                node.label,
                node.title,
                node.body != null && nodes.any { it.parentId == node.id },
            )
        }
        nodes.forEach { node ->
            var position = 0
            node.body?.let { body ->
                val textRevision = UUID.randomUUID()
                val textLogical = legacyBodyLogicalId(logicalIds.getValue(node.id))
                insertText(textRevision, textLogical, versionId, null, body, emptyList())
                insertEntry(revisions.getValue(node.id), position++, textRevision, null)
            }
            nodes.filter { it.parentId == node.id }.forEach { child -> insertEntry(revisions.getValue(node.id), position++, null, revisions.getValue(child.id)) }
            seal(revisions.getValue(node.id))
        }
        replaceRoots(versionId, nodes.filter { it.parentId == null }.map { revisions.getValue(it.id) }, canonical = false)
        nodes.forEach { node ->
            jdbc.update("UPDATE content_occurrences SET id = ? WHERE version_id = ? AND logical_id = ? AND id <> ?", node.id, versionId, logicalIds.getValue(node.id), node.id)
        }
        jdbc.update("UPDATE content_snapshots SET legacy_dirty = FALSE WHERE version_id = ?", versionId)
    }

    /** Stores an unsealed structural revision with its logical identity, predecessor and lineage. */
    fun insertNode(id: UUID, logical: UUID, version: UUID, predecessor: UUID?, kind: String, label: String?, title: String?, inferred: Boolean = false, lineage: List<UUID> = emptyList()) {
        jdbc.update({ connection ->
            connection.prepareStatement("INSERT INTO content_node_revisions(id, logical_id, origin_version_id, predecessor_id, kind, label, title, order_inferred, lineage) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)").apply {
                setObject(1, id)
                setObject(2, logical)
                setObject(3, version)
                setObject(4, predecessor)
                setString(5, kind)
                setString(6, label)
                setString(7, title)
                setBoolean(8, inferred)
                setArray(9, connection.createArrayOf("uuid", lineage.toTypedArray()))
            }
        })
    }

    /** Stores a text revision with its origin, predecessor, lineage and serialized rich content. */
    fun insertText(id: UUID, logical: UUID, version: UUID, predecessor: UUID?, text: String, lineage: List<UUID>, format: String = "plain", rich: OrderedRichContent = OrderedRichContent()) {
        jdbc.update({ connection ->
            connection.prepareStatement("INSERT INTO content_text_revisions(id, logical_id, origin_version_id, predecessor_id, text, lineage, entry_format, rich_content) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb)").apply {
                setObject(1, id)
                setObject(2, logical)
                setObject(3, version)
                setObject(4, predecessor)
                setString(5, text)
                setArray(6, connection.createArrayOf("uuid", lineage.toTypedArray()))
                setString(7, format)
                setString(8, mapper.writeValueAsString(rich))
            }
        })
    }

    /** Records the text or child revision occupying one position in its parent revision. */
    fun insertEntry(parent: UUID, position: Int, text: UUID?, child: UUID?) {
        jdbc.update("INSERT INTO content_revision_entries(parent_revision_id, position, text_revision_id, child_revision_id) VALUES (?, ?, ?, ?)", parent, position, text, child)
    }

    /** Associates the version with the settings revision if its constitution matches or has not been set. */
    fun bind(version: UUID, constitution: UUID, settings: UUID) {
        jdbc.update("UPDATE content_snapshots SET constitution_id = ?, settings_revision_id = ? WHERE version_id = ? AND (constitution_id IS NULL OR constitution_id = ?)", constitution, settings, version, constitution)
    }

    /**
     * Replaces the ordered root list, advances the generation and registers occurrences for reachable
     * revisions. Existing draft occurrence IDs survive subsequent saves.
     */
    fun replaceRoots(version: UUID, roots: List<UUID>, canonical: Boolean = true, source: OrderedSnapshot? = null) {
        jdbc.update("DELETE FROM content_snapshot_roots WHERE version_id = ?", version)
        roots.forEachIndexed { index, revision -> jdbc.update("INSERT INTO content_snapshot_roots(version_id, position, revision_id) VALUES (?, ?, ?)", version, index, revision) }
        jdbc.update("UPDATE content_snapshots SET generation = generation + 1, canonical = ?, legacy_dirty = FALSE WHERE version_id = ?", canonical, version)
        val old = jdbc.query("SELECT logical_id, id FROM content_occurrences WHERE version_id = ?", { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getObject(2, UUID::class.java) }, version).toMap()
        // Draft occurrence IDs survive successive saves; published occurrence rows never change.
        val sourceOccurrences = mutableMapOf<UUID, UUID>()

        /** Indexes source node and text occurrences by logical identity for predecessor links. */
        fun collectSource(node: OrderedNode) {
            sourceOccurrences[node.logicalId] = node.occurrenceId
            node.content.forEach { entry ->
                entry.node?.let(::collectSource)
                if (entry.type == "text") sourceOccurrences[entry.logicalId!!] = entry.occurrenceId!!
            }
        }
        source?.roots?.forEach(::collectSource)
        roots.forEach { root -> registerOccurrences(version, root, old, sourceOccurrences) }
    }

    /** Traverses a revision subtree and registers each node and text occurrence for the target version. */
    private fun registerOccurrences(version: UUID, revision: UUID, old: Map<UUID, UUID>, source: Map<UUID, UUID>) {
        val node = nodeRecord(revision)
        occurrence(version, node.logicalId, revision, false, old[node.logicalId], source[node.logicalId])
        entryReferences(revision).forEach { (text, child) ->
            if (child != null) registerOccurrences(version, child, old, source)
            if (text != null) {
                val record = textRecord(text)
                occurrence(version, record.logicalId, text, true, old[record.logicalId], source[record.logicalId])
            }
        }
    }

    /** Upserts the version-scoped occurrence and its revision, retaining a recorded predecessor on repeated writes. */
    private fun occurrence(version: UUID, logical: UUID, revision: UUID, text: Boolean, oldId: UUID?, predecessor: UUID?) {
        jdbc.update(
            "INSERT INTO content_occurrences(id, version_id, logical_id, node_revision_id, text_revision_id, predecessor_id) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (version_id, logical_id) DO UPDATE SET node_revision_id = EXCLUDED.node_revision_id, text_revision_id = EXCLUDED.text_revision_id, predecessor_id = COALESCE(content_occurrences.predecessor_id, EXCLUDED.predecessor_id)",
            oldId ?: UUID.nameUUIDFromBytes("$version:$logical".toByteArray()),
            version,
            logical,
            if (text) null else revision,
            if (text) revision else null,
            predecessor,
        )
    }

    /** Reads snapshot metadata and resolves each root revision in its stored position. */
    fun snapshot(version: UUID): OrderedSnapshot {
        val metadata = jdbc.query("SELECT generation, settings_revision_id FROM content_snapshots WHERE version_id = ?", { rs, _ -> rs.getLong(1) to rs.getObject(2, UUID::class.java) }, version).firstOrNull()
            ?: throw NotFoundException("Unknown content snapshot '$version'")
        val roots = jdbc.query("SELECT revision_id FROM content_snapshot_roots WHERE version_id = ? ORDER BY position", { rs, _ -> rs.getObject(1, UUID::class.java) }, version)
        return OrderedSnapshot(version, metadata.first, metadata.second, roots.map { resolveNode(version, it, emptySet()) })
    }

    /**
     * Reconstructs an ordered subtree with version-specific occurrence IDs, preserving rich text and entry
     * order. Rejects cycles and paths deeper than 128 nodes.
     */
    fun resolveNode(version: UUID, revision: UUID, path: Set<UUID>): OrderedNode {
        require(revision !in path) { "Cycle in revision references" }
        require(path.size < 128) { "Content hierarchy exceeds 128 levels" }
        val row = nodeRecord(revision)
        val content = entryReferences(revision).map { (text, child) ->
            if (child != null) {
                OrderedEntry("child", node = resolveNode(version, child, path + revision))
            } else {
                val record = textRecord(text!!)
                OrderedEntry("text", logicalId = record.logicalId, revisionId = text, occurrenceId = occurrenceId(version, record.logicalId), text = record.text, lineage = record.lineage, format = record.format.takeIf { it != "plain" }, table = record.rich.table, footnoteLabel = record.rich.footnoteLabel, references = record.rich.references, annotation = record.rich.annotation, marks = record.rich.marks, lineBreaksBefore = record.rich.lineBreaksBefore)
            }
        }
        return OrderedNode(row.logicalId, revision, occurrenceId(version, row.logicalId), row.kind, row.label, row.title, content, row.inferred, row.lineage)
    }

    /** Reads the structural revision's logical identity, presentation fields and lineage. */
    fun nodeRecord(revision: UUID): NodeRecord = jdbc.query(
        "SELECT logical_id, kind, label, title, order_inferred, lineage FROM content_node_revisions WHERE id = ?",
        { rs, _ -> NodeRecord(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5), (rs.getArray(6).array as Array<*>).map { UUID.fromString(it.toString()) }) },
        revision,
    ).firstOrNull() ?: throw NotFoundException("Unknown node revision '$revision'")

    /** Loads the text revision and deserializes its rich content. */
    fun textRecord(revision: UUID): TextRecord = jdbc.query("SELECT logical_id, text, lineage, entry_format, rich_content::text FROM content_text_revisions WHERE id = ?", { rs, _ -> TextRecord(rs.getObject(1, UUID::class.java), rs.getString(2), (rs.getArray(3).array as Array<*>).map { UUID.fromString(it.toString()) }, rs.getString(4), mapper.readValue(rs.getString(5), OrderedRichContent::class.java)) }, revision).firstOrNull()
        ?: throw NotFoundException("Unknown text revision '$revision'")

    data class TextRecord(val logicalId: UUID, val text: String, val lineage: List<UUID>, val format: String, val rich: OrderedRichContent)

    /** Lists a parent revision's text and child revision pointers by stored position. */
    fun entryReferences(revision: UUID): List<Pair<UUID?, UUID?>> = jdbc.query("SELECT text_revision_id, child_revision_id FROM content_revision_entries WHERE parent_revision_id = ? ORDER BY position", { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getObject(2, UUID::class.java) }, revision)

    /** Reads the predecessor occurrence ID, if recorded. */
    fun occurrencePredecessor(id: UUID): UUID? = jdbc.query("SELECT predecessor_id FROM content_occurrences WHERE id = ?", { rs, _ -> rs.getObject(1, UUID::class.java) }, id).firstOrNull()

    /** Reads the predecessor from the structural or text revision table selected by the caller. */
    fun revisionPredecessor(id: UUID, text: Boolean): UUID? = jdbc.query(
        "SELECT predecessor_id FROM ${if (text) "content_text_revisions" else "content_node_revisions"} WHERE id = ?",
        { rs, _ -> rs.getObject(1, UUID::class.java) },
        id,
    ).firstOrNull()

    /** Derives a legacy body's logical UUID from the same MD5 bytes used by the database migration. */
    private fun legacyBodyLogicalId(logical: UUID): UUID {
        // Match PostgreSQL md5(logical_id::text || ':body')::uuid without UUID version-bit rewriting.
        val bytes = ByteBuffer.wrap(MessageDigest.getInstance("MD5").digest("$logical:body".toByteArray(Charsets.UTF_8)))
        return UUID(bytes.long, bytes.long)
    }

    /** Looks up the snapshot version that owns an occurrence. */
    fun occurrenceVersion(id: UUID): UUID? = jdbc.query("SELECT version_id FROM content_occurrences WHERE id = ?", { rs, _ -> rs.getObject(1, UUID::class.java) }, id).firstOrNull()

    /** Reads the stored occurrence ID or derives a stable ID from the version and logical identity. */
    private fun occurrenceId(version: UUID, logical: UUID): UUID = jdbc.query("SELECT id FROM content_occurrences WHERE version_id = ? AND logical_id = ?", { rs, _ -> rs.getObject(1, UUID::class.java) }, version, logical).firstOrNull()
        ?: UUID.nameUUIDFromBytes("$version:$logical".toByteArray())

    data class NodeRecord(val logicalId: UUID, val kind: String, val label: String?, val title: String?, val inferred: Boolean, val lineage: List<UUID>)
    private data class LegacyNode(val id: UUID, val parentId: UUID?, val kind: String, val label: String?, val title: String?, val body: String?, val predecessorId: UUID?)
}
