package com.constitutionatlas.platform

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import tools.jackson.databind.JsonNode
import java.util.UUID

/**
 * [logicalId] survives revisions; [revisionId] identifies immutable content;
 * [occurrenceId] identifies its position in this version. Labels are authored text,
 * not identity, and [content] preserves the order of text and child units.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class OrderedNode(
    val logicalId: UUID,
    val revisionId: UUID,
    val occurrenceId: UUID,
    val kind: String,
    val label: String?,
    val title: String?,
    val content: List<OrderedEntry>,
    val orderInferred: Boolean = false,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val lineage: List<UUID> = emptyList(),
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class OrderedEntry(
    val type: String,
    val node: OrderedNode? = null,
    val logicalId: UUID? = null,
    val revisionId: UUID? = null,
    val occurrenceId: UUID? = null,
    val text: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val lineage: List<UUID> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val format: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val table: OrderedTable? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val footnoteLabel: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val references: List<OrderedInlineReference> = emptyList(),
    @get:com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    val annotation: OrderedAnnotation? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val marks: List<OrderedTextMark> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    @param:tools.jackson.databind.annotation.JsonDeserialize(converter = com.constitutionatlas.platform.LineBreakCountConverter::class)
    @param:com.fasterxml.jackson.annotation.JsonSetter(nulls = com.fasterxml.jackson.annotation.Nulls.FAIL)
    val lineBreaksBefore: Int = 0,
)

data class OrderedTableCell(
    val logicalId: UUID,
    val text: String,
    val header: Boolean = false,
    val rowSpan: Int = 1,
    val colSpan: Int = 1,
    val headers: List<UUID> = emptyList(),
) : StrictOrderedWrite()

data class OrderedTableRow(val logicalId: UUID, val cells: List<OrderedTableCell>) : StrictOrderedWrite()

data class OrderedTable(val caption: String? = null, val rows: List<OrderedTableRow>) : StrictOrderedWrite() {
    /** Flattens table cells with spaces between cells and newlines between rows. */
    fun plainText(): String = rows.joinToString("\n") { row -> row.cells.joinToString(" ") { it.text } }
}

data class OrderedReferenceTarget(
    val type: String,
    val logicalId: UUID? = null,
    val url: String? = null,
    val footnoteId: UUID? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val documentId: UUID? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val documentRevision: Int? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val locator: String? = null,
) : StrictOrderedWrite()

data class OrderedInlineReference(val logicalId: UUID, val start: Int, val end: Int, val target: OrderedReferenceTarget) : StrictOrderedWrite()

/** Exact UTF-16 text offsets, shared with the browser. Different styles may overlap. */
data class OrderedTextMark(val type: String, val start: Int, val end: Int) : StrictOrderedWrite()

data class OrderedRichContent(
    val table: OrderedTable? = null,
    val footnoteLabel: String? = null,
    val references: List<OrderedInlineReference> = emptyList(),
    @get:com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    val annotation: OrderedAnnotation? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val marks: List<OrderedTextMark> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    @param:tools.jackson.databind.annotation.JsonDeserialize(converter = com.constitutionatlas.platform.LineBreakCountConverter::class)
    @param:com.fasterxml.jackson.annotation.JsonSetter(nulls = com.fasterxml.jackson.annotation.Nulls.FAIL)
    val lineBreaksBefore: Int = 0,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class OrderedSnapshot(
    val versionId: UUID,
    val generation: Long,
    val settingsRevisionId: UUID?,
    val roots: List<OrderedNode>,
)

/** Traversal preserves stored order and exact text bytes. Headings are metadata, not body text. */
object OrderedContentText {
    /**
     * Renders entries in stored order, honoring explicit line breaks even on empty entries. Inserts a
     * space at a child boundary only when the adjacent text has no separating whitespace.
     */
    fun entries(content: List<OrderedEntry>): String = buildString {
        var previousChild = false
        for (entry in content) {
            val child = entry.type == "child"
            val part = entryText(entry)
            if (entry.lineBreaksBefore > 0) append("\n".repeat(entry.lineBreaksBefore))
            if (part.isEmpty()) continue
            if (entry.lineBreaksBefore == 0 && isNotEmpty() && (child || previousChild) && !last().isWhitespace() && !part.first().isWhitespace()) {
                append(' ')
            }
            append(part)
            previousChild = child
        }
    }

    /**
     * Returns the text entry's payload or recursively renders a child. Rejects incomplete or unknown
     * entries.
     */
    private fun entryText(entry: OrderedEntry): String = when (entry.type) {
        "text" -> requireNotNull(entry.text) { "Ordered text entry has no text" }
        "child" -> entries(requireNotNull(entry.node) { "Ordered child entry has no node" }.content)
        else -> throw IllegalArgumentException("Unknown ordered entry type '${entry.type}'")
    }
}

data class OrderedNodeWrite(
    val revisionId: UUID? = null,
    val logicalId: UUID? = null,
    val predecessorRevisionId: UUID? = null,
    val kind: String? = null,
    val label: String? = null,
    val title: String? = null,
    val content: List<OrderedEntryWrite>? = null,
    val lineage: List<UUID> = emptyList(),
) : StrictOrderedWrite()

data class OrderedEntryWrite(
    val type: String,
    val node: OrderedNodeWrite? = null,
    val revisionId: UUID? = null,
    val logicalId: UUID? = null,
    val predecessorRevisionId: UUID? = null,
    val text: String? = null,
    val lineage: List<UUID> = emptyList(),
    val format: String? = null,
    val table: OrderedTable? = null,
    val footnoteLabel: String? = null,
    val references: List<OrderedInlineReference> = emptyList(),
    @get:com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    val annotation: OrderedAnnotation? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val marks: List<OrderedTextMark> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    @param:tools.jackson.databind.annotation.JsonDeserialize(converter = com.constitutionatlas.platform.LineBreakCountConverter::class)
    @param:com.fasterxml.jackson.annotation.JsonSetter(nulls = com.fasterxml.jackson.annotation.Nulls.FAIL)
    val lineBreaksBefore: Int = 0,
) : StrictOrderedWrite()

data class OrderedSnapshotWrite(
    val expectedGeneration: Long,
    val sourceVersionId: UUID? = null,
    val sourceGeneration: Long? = null,
    val roots: List<OrderedNodeWrite>,
    val publishAttemptId: UUID? = null,
) : StrictOrderedWrite()

open class StrictOrderedWrite {
    /** Rejects unrecognized JSON properties during deserialization of an ordered-content write. */
    @JsonAnySetter
    fun rejectUnknown(name: String, value: JsonNode): Unit = throw IllegalArgumentException("Unexpected content field '$name'")
}
