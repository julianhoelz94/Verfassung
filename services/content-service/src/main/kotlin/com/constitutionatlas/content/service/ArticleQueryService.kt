package com.constitutionatlas.content.service

import com.constitutionatlas.content.api.ArticleDetail
import com.constitutionatlas.content.api.ArticleSummary
import com.constitutionatlas.content.api.ArticleWrite
import com.constitutionatlas.content.api.ContentNodeDto
import com.constitutionatlas.content.api.NodeWrite
import com.constitutionatlas.content.api.OrderedNode
import com.constitutionatlas.content.client.PublicationGuard
import com.constitutionatlas.content.repo.ArticleRepository
import com.constitutionatlas.content.repo.ContentNodeInsert
import com.constitutionatlas.content.repo.ContentNodeRecord
import com.constitutionatlas.content.repo.OrderedContentRepository
import com.constitutionatlas.platform.NotFoundException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@Service
class ArticleQueryService(
    private val articleRepository: ArticleRepository,
    private val publicationGuard: PublicationGuard,
    private val ordered: OrderedContentService,
    private val orderedRepository: OrderedContentRepository,
    private val receipts: com.constitutionatlas.content.repo.OrderedPublishReceiptRepository,
) {
    /**
     * Lists root articles from the authoritative ordered snapshot or the legacy tree. Including the body
     * also loads the compatibility child tree.
     */
    fun listByVersion(
        versionId: UUID,
        offset: Int = 0,
        limit: Int? = null,
        includeBody: Boolean = false,
    ): List<ArticleSummary> {
        if (orderedRepository.canonical(versionId)) {
            return ordered.get(versionId).roots.drop(offset).let { if (limit == null) it else it.take(limit) }.mapIndexed { index, root ->
                summary(root, versionId, offset + index + 1, includeBody)
            }
        }
        val items = articleRepository.listByVersion(versionId, offset, limit, includeBody)
        if (!includeBody) {
            return items
        }
        return items.map { attachChildren(it) }
    }

    /** Returns a page of ordered root summaries and the total root count before pagination. */
    fun listUnits(version: UUID, offset: Int, limit: Int, includeBody: Boolean): Pair<List<ArticleSummary>, Int> {
        val roots = ordered.get(version).roots
        val legacyIdentity = !orderedRepository.canonical(version)
        return roots.drop(offset).take(limit).mapIndexed { index, root ->
            summary(root, version, offset + index + 1, includeBody, legacyIdentity)
        } to roots.size
    }

    /**
     * Locates a root occurrence within a version and returns its ordered content, lineage and
     * compatibility fields. An occurrence outside the snapshot is rejected.
     */
    fun getUnit(version: UUID, id: UUID): ArticleDetail {
        val roots = ordered.get(version).roots
        val index = roots.indexOfFirst { it.occurrenceId == id }
        if (index < 0) throw NotFoundException("Unit is not on this version")
        val root = roots[index]
        return ArticleDetail(
            root.occurrenceId, version, root.label.orEmpty(), root.title.orEmpty(), ordered.plainText(root), index + 1, root.kind,
            children = compatibilityChildren(root), predecessorId = orderedRepository.occurrencePredecessor(id), content = root.content, logicalId = root.logicalId, revisionId = root.revisionId, legacyIdentity = !orderedRepository.canonical(version), lineage = root.lineage,
        )
    }

    /** Counts ordered roots for canonical snapshots and stored legacy roots otherwise. */
    fun countByVersion(versionId: UUID): Int = if (orderedRepository.canonical(versionId)) ordered.get(versionId).roots.size else articleRepository.countByVersion(versionId)

    /** Resolves a canonical root occurrence or loads the legacy article and its child tree. */
    fun getById(id: UUID): ArticleDetail {
        orderedRepository.occurrenceVersion(id)?.let { version ->
            if (orderedRepository.canonical(version)) {
                return getUnit(version, id)
            }
        }
        val article = articleRepository.findById(id) ?: throw NotFoundException("Unknown article '$id'")
        return attachChildren(article)
    }

    /**
     * Replaces all roots in a writable legacy version in one transaction. It checks that article numbers,
     * positions and supplied node IDs are unique before replacing the trees.
     */
    @Transactional
    fun replaceForVersion(versionId: UUID, articles: List<ArticleWrite>): List<ArticleSummary> {
        publicationGuard.requireWritable(versionId)
        requireLegacy(versionId)
        orderedRepository.invalidateLegacy(versionId)
        val numbers = articles.map { it.articleNumber.trim() }
        if (numbers.toSet().size != numbers.size) {
            throw IllegalArgumentException("articleNumber values must be unique")
        }
        val orders = articles.map { it.sortOrder }
        if (orders.toSet().size != orders.size) {
            throw IllegalArgumentException("sortOrder values must be unique")
        }
        val assigned = assignedIds(articles)
        if (assigned.size != assigned.toSet().size) {
            throw IllegalArgumentException("node id values must be unique")
        }
        articleRepository.deleteForVersion(versionId)
        articles.forEach { article ->
            val id = article.id ?: UUID.randomUUID()
            val hasNodes = article.nodes.isNotEmpty()
            articleRepository.insertNode(
                ContentNodeInsert(
                    id = id,
                    versionId = versionId,
                    kind = "article",
                    parentId = null,
                    label = article.articleNumber,
                    number = article.articleNumber,
                    title = article.title,
                    body = if (hasNodes) null else article.body,
                    sortOrder = article.sortOrder,
                    predecessorId = article.predecessorId,
                ),
            )
            article.nodes.forEachIndexed { index, node ->
                insertWriteNode(versionId, id, node, index + 1)
            }
        }
        return listByVersion(versionId)
    }

    /**
     * Updates the article title and wording on a writable legacy version. Matching the projected child
     * text preserves the tree, while different wording replaces the children with a body.
     */
    @Transactional
    fun updateText(id: UUID, title: String, body: String): ArticleDetail {
        if (title.isBlank()) {
            throw IllegalArgumentException("title must not be blank")
        }
        val current = articleRepository.findById(id) ?: throw NotFoundException("Unknown article '$id'")
        publicationGuard.requireWritable(current.versionId)
        requireLegacy(current.versionId)
        orderedRepository.invalidateLegacy(current.versionId)
        val children = articleRepository.listChildren(id)
        val flattened = projectedBody(null, children).orEmpty()
        val keepTree = children.isNotEmpty() && body.trim() == flattened.trim()
        if (keepTree) {
            if (!articleRepository.updateRoot(id, title, body = null)) {
                throw NotFoundException("Unknown article '$id'")
            }
        } else {
            articleRepository.deleteChildren(id)
            if (!articleRepository.updateRoot(id, title, body)) {
                throw NotFoundException("Unknown article '$id'")
            }
        }
        return getById(id)
    }

    /** Trims a legacy node's title and permits clearing it only on a non-root node. */
    @Transactional
    fun updateNodeTitle(id: UUID, title: String?): ContentNodeDto {
        if (!articleRepository.nodeExists(id)) {
            throw NotFoundException("Unknown node '$id'")
        }
        val versionId = articleRepository.versionIdOfNode(id)
            ?: throw NotFoundException("Unknown node '$id'")
        publicationGuard.requireWritable(versionId)
        requireLegacy(versionId)
        orderedRepository.invalidateLegacy(versionId)
        val parentId = articleRepository.parentIdOf(id)
        val stored = title?.trim()?.takeIf { it.isNotEmpty() }
        if (parentId == null) {
            val required = stored ?: throw IllegalArgumentException("title must not be blank")
            articleRepository.updateNodeTitle(id, required)
        } else {
            articleRepository.updateNodeTitle(id, stored)
        }
        return articleRepository.findNode(id) ?: throw NotFoundException("Unknown node '$id'")
    }

    /**
     * Absorbs disallowed kinds deepest first in a writable legacy version. A disallowed root takes the
     * first retained kind, and the return value counts processed nodes.
     */
    @Transactional
    fun restructure(versionId: UUID, keepKinds: List<String>): Int {
        val kinds = keepKinds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (kinds.isEmpty()) {
            throw IllegalArgumentException("keepKinds must not be empty")
        }
        publicationGuard.requireWritable(versionId)
        requireLegacy(versionId)
        orderedRepository.invalidateLegacy(versionId)
        var absorbed = 0
        while (true) {
            val removed = articleRepository.listNodesOutsideKinds(versionId, kinds)
            if (removed.isEmpty()) {
                break
            }
            absorb(nextVictim(removed, nodeDepths(versionId)), kinds.first())
            absorbed += 1
        }
        return absorbed
    }

    /** Locks the snapshot and rejects legacy writes to sealed or canonical ordered content. */
    private fun requireLegacy(version: UUID) {
        orderedRepository.lock(version)
        if (receipts.forVersion(version) != null) throw ResponseStatusException(HttpStatus.CONFLICT, "Approved snapshot is sealed for publication")
        if (orderedRepository.canonical(version)) throw ResponseStatusException(HttpStatus.CONFLICT, "Use ordered content writes; legacy writes cannot preserve revision identity and mixed order")
    }

    /** Projects an ordered root into the article listing, including its body and compatibility children on request. */
    private fun summary(root: OrderedNode, version: UUID, sortOrder: Int, includeBody: Boolean, legacyIdentity: Boolean? = null): ArticleSummary =
        ArticleSummary(
            root.occurrenceId, version, root.label.orEmpty(), root.title.orEmpty(), sortOrder,
            body = if (includeBody) ordered.plainText(root) else null,
            children = if (includeBody) compatibilityChildren(root) else null,
            predecessorId = orderedRepository.occurrencePredecessor(root.occurrenceId),
            content = if (includeBody) root.content else null, logicalId = root.logicalId, revisionId = root.revisionId,
            kind = root.kind, legacyIdentity = legacyIdentity, lineage = root.lineage,
        )

    /** Projects only child entries into the legacy tree, numbering them in authored order. */
    private fun compatibilityChildren(node: OrderedNode): List<ContentNodeDto> =
        node.content.mapNotNull { it.node }.mapIndexed { index, child -> compatibilityNode(child, index + 1) }

    /** Builds the legacy view of a structural node while preserving its ordered content and logical identity. */
    private fun compatibilityNode(node: OrderedNode, sortOrder: Int): ContentNodeDto =
        ContentNodeDto(
            node.occurrenceId, node.kind, node.label, node.label, node.title,
            com.constitutionatlas.platform.OrderedContentText.entries(node.content.filter { it.type == "text" }), sortOrder,
            compatibilityChildren(node), predecessorId = orderedRepository.occurrencePredecessor(node.occurrenceId), content = node.content, logicalId = node.logicalId, revisionId = node.revisionId, lineage = node.lineage,
        )

    /** Recursively inserts legacy children at their declared sibling positions, generating missing IDs. */
    private fun insertWriteNode(versionId: UUID, parentId: UUID, node: NodeWrite, sortOrder: Int) {
        val id = node.id ?: UUID.randomUUID()
        articleRepository.insertNode(
            ContentNodeInsert(
                id = id,
                versionId = versionId,
                kind = node.kind,
                parentId = parentId,
                label = node.label,
                number = node.label,
                title = node.title,
                body = if (node.children.isNotEmpty()) null else node.body,
                sortOrder = sortOrder,
                predecessorId = node.predecessorId,
            ),
        )
        node.children.forEachIndexed { index, child ->
            insertWriteNode(versionId, id, child, index + 1)
        }
    }

    /** Collects explicitly supplied article and descendant IDs for duplicate detection before replacement. */
    private fun assignedIds(articles: List<ArticleWrite>): List<UUID> {
        val ids = mutableListOf<UUID>()

        /** Collects the supplied IDs from a proposed legacy subtree. */
        fun walk(node: NodeWrite) {
            node.id?.let { ids += it }
            node.children.forEach(::walk)
        }
        articles.forEach { article ->
            article.id?.let { ids += it }
            article.nodes.forEach(::walk)
        }
        return ids
    }

    /** Selects the deepest disallowed node, breaking ties by sort order and then ID. */
    private fun nextVictim(removed: List<ContentNodeRecord>, depths: Map<UUID, Int>): ContentNodeRecord {
        val maxDepth = removed.maxOf { depths[it.id] ?: 0 }
        return removed
            .filter { (depths[it.id] ?: 0) == maxDepth }
            .sortedWith(compareBy<ContentNodeRecord> { it.sortOrder }.thenBy { it.id.toString() })
            .first()
    }

    /** Computes each stored node's depth from the version's parent map. */
    private fun nodeDepths(versionId: UUID): Map<UUID, Int> {
        val parents = articleRepository.parentMap(versionId)
        val memo = mutableMapOf<UUID, Int>()

        /** Memoizes the distance from this node to its root. */
        fun depth(id: UUID): Int {
            memo[id]?.let { return it }
            val parent = parents[id] ?: return 0.also { memo[id] = 0 }
            val value = depth(parent) + 1
            memo[id] = value
            return value
        }
        parents.keys.forEach { depth(it) }
        return memo
    }

    /** Retypes a root or folds a non-root node's body and children into its parent before deleting it. */
    private fun absorb(node: ContentNodeRecord, fallbackRootKind: String) {
        val parentId = node.parentId
        if (parentId == null) {
            articleRepository.updateKind(node.id, fallbackRootKind)
            return
        }
        val extra = node.body?.trim().orEmpty()
        if (extra.isNotEmpty()) {
            val parentBody = articleRepository.bodyOf(parentId)
            val joined = listOf(parentBody?.trim().orEmpty(), extra).filter { it.isNotEmpty() }.joinToString(" ")
            articleRepository.updateBody(parentId, joined)
        }
        articleRepository.listChildOrders(node.id).forEach { (childId, childOrder) ->
            articleRepository.reparent(childId, parentId, node.sortOrder * 1_000 + childOrder)
        }
        articleRepository.deleteNode(node.id)
    }

    /** Adds the legacy child tree and projected wording to the article summary. */
    private fun attachChildren(item: ArticleSummary): ArticleSummary {
        val children = articleRepository.listChildren(item.id)
        return item.copy(body = projectedBody(item.body, children), children = children)
    }

    /** Adds the child tree and projected wording to the article detail, defaulting missing text to empty. */
    private fun attachChildren(article: ArticleDetail): ArticleDetail {
        val children = articleRepository.listChildren(article.id)
        return article.copy(body = projectedBody(article.body, children).orEmpty(), children = children)
    }

    /** Uses flattened child wording when there are children, otherwise the stored body. */
    private fun projectedBody(stored: String?, children: List<ContentNodeDto>): String? =
        if (children.isNotEmpty()) ContentTrees.flattenText(children) else stored
}
