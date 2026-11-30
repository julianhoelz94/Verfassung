package com.constitutionatlas.platform

/** Compares the content and identities of a retried write with an already persisted snapshot. */
object OrderedContentFidelity {
    /**
     * Checks whether persisted roots represent the submitted write in the same order.
     *
     * Supplied node and text-entry logical IDs must match. Nonempty lineage is compared on text entries.
     * Text, rich formatting, references and nested children are compared entry by entry.
     */
    fun matches(expected: List<OrderedNodeWrite>, actual: List<OrderedNode>): Boolean {
        /** Compares one submitted node and its descendants with the corresponding stored node. */
        fun node(left: OrderedNodeWrite, right: OrderedNode): Boolean =
            (left.logicalId == null || left.logicalId == right.logicalId) &&
                (left.kind == null || left.kind == right.kind) &&
                left.label == right.label &&
                left.title == right.title &&
                left.content.orEmpty().size == right.content.size &&
                left.content.orEmpty().zip(right.content).all { (a, b) ->
                    a.type == b.type &&
                        if (a.type == "child") {
                            a.node != null && b.node != null && node(a.node, b.node)
                        } else {
                            (a.logicalId == null || a.logicalId == b.logicalId) &&
                                (a.text == b.text || a.text == null && a.format == "table") &&
                                (a.format ?: "plain") == (b.format ?: "plain") &&
                                a.table == b.table &&
                                a.footnoteLabel == b.footnoteLabel &&
                                a.references == b.references &&
                                a.annotation == b.annotation &&
                                a.marks == b.marks &&
                                a.lineBreaksBefore == b.lineBreaksBefore &&
                                (a.lineage.isEmpty() || a.lineage == b.lineage)
                        }
                }
        return expected.size == actual.size && expected.zip(actual).all { (left, right) -> node(left, right) }
    }
}
