package com.constitutionatlas.content.service

import com.constitutionatlas.content.api.ContentNodeDto

internal object ContentTrees {
    /** Joins the trimmed, nonblank bodies of legacy nodes in preorder for article text projection. */
    fun flattenText(nodes: List<ContentNodeDto>): String = flatten(nodes, { it.body }, { it.children })

    /** Collects each root's body segments in tree order and joins them with a single space. */
    private fun <T> flatten(
        nodes: List<T>,
        body: (T) -> String?,
        children: (T) -> List<T>,
    ): String = nodes.flatMap { collect(it, body, children) }.joinToString(" ")

    /** Returns the node's nonblank wording followed by its descendants' wording. */
    private fun <T> collect(
        node: T,
        body: (T) -> String?,
        children: (T) -> List<T>,
    ): List<String> {
        val own = body(node)?.trim()?.takeIf { it.isNotEmpty() }
        return listOfNotNull(own) + children(node).flatMap { collect(it, body, children) }
    }
}
