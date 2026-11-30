package com.constitutionatlas.catalog.service

import com.constitutionatlas.catalog.ConflictException
import com.constitutionatlas.catalog.api.SaveWikiPage
import com.constitutionatlas.catalog.api.WikiPageRevision
import com.constitutionatlas.catalog.client.WikiMedia
import com.constitutionatlas.catalog.repo.WikiRepository
import com.constitutionatlas.platform.NotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class WikiService(private val repo: WikiRepository, private val media: WikiMedia) {
    /** Returns the currently published revision, or null if this Wiki target has none. */
    fun published(targetType: String, targetId: UUID): WikiPageRevision? {
        val kind = requireTarget(targetType, targetId)
        return repo.published(kind, targetId)
    }

    /** Returns the latest revision for editing, or null if no page revision exists. */
    fun draft(targetType: String, targetId: UUID): WikiPageRevision? {
        val kind = requireTarget(targetType, targetId)
        return repo.latest(kind, targetId)
    }

    /** Lists a bounded page of revision history for an existing Wiki target. */
    fun history(targetType: String, targetId: UUID, limit: Int = 25, offset: Int = 0): List<WikiPageRevision> {
        val kind = requireTarget(targetType, targetId)
        require(limit in 1..100 && offset >= 0) { "History page must have a limit of 1–100 and non-negative offset" }
        return repo.history(kind, targetId, limit, offset)
    }

    /** Returns a specific revision of the target only if it has been published. */
    fun publishedRevision(targetType: String, targetId: UUID, revisionId: UUID): WikiPageRevision? {
        val kind = requireTarget(targetType, targetId)
        return repo.publishedRevision(kind, targetId, revisionId)
    }

    /**
     * Validates page content and document pins, then appends against the expected revision under lock. An
     * identical retry of the current draft returns that revision.
     */
    @Transactional
    fun save(targetType: String, targetId: UUID, request: SaveWikiPage, actorId: UUID): WikiPageRevision {
        val kind = requireTarget(targetType, targetId)
        require(request.summary.isNotBlank() && request.summary.length <= 500) { "Summary must be 1–500 characters" }
        require(request.body.length <= 20000) { "Body must be at most 20,000 characters" }
        require(request.citations.size <= 100 && request.citations.map { it.documentId }.distinct().size == request.citations.size) { "Invalid citation count" }
        request.citations.forEach { require(it.revision > 0 && it.title.isNotBlank() && it.title.length <= 500 && (it.citationNote?.length ?: 0) <= 4000) { "Invalid document citation" } }
        require(request.citations.all { citation -> request.images.none { image -> image.documentId == citation.documentId && image.revision != citation.revision } }) { "A picture and citation of the same document must use the same revision" }
        require(request.images.map { it.documentId }.distinct().size == request.images.size) { "Duplicate image" }
        require(request.images.size <= 30) { "Page may contain at most 30 images" }
        require(request.sourceUrls.size <= 20) { "Page may contain at most 20 sources" }
        request.sourceUrls.forEach { source ->
            require(source.length <= 2048 && (source.startsWith("https://") || source.startsWith("http://"))) { "Source URLs must be HTTP(S) and at most 2,048 characters" }
        }
        request.images.forEach { image ->
            require(image.revision > 0) { "Image revision must be positive" }
            require(image.placement in setOf("before_body", "after_body")) { "Image placement must be before or after the page text" }
            require(image.alt.isNotBlank() && image.alt.length <= 500) { "Image alt text is required and must be at most 500 characters" }
            require(image.caption == null || image.caption.length <= 1000) { "Image caption is too long" }
            require(image.credit == null || image.credit.length <= 500) { "Image credit is too long" }
            require(image.rights == null || image.rights.length <= 500) { "Image rights text is too long" }
            require(image.sourceUrl == null || image.sourceUrl.startsWith("https://") || image.sourceUrl.startsWith("http://")) { "Image source URL must be HTTP(S)" }
        }
        val bodyDocument = request.bodyDocument?.takeUnless { it.isNull }
        val body = WikiRichText.body(bodyDocument, request.citations) ?: request.body.trim()
        val pageId = repo.ensurePage(kind, targetId)
        repo.lockPage(pageId)
        val current = repo.latest(kind, targetId)
        if (request.operationId != null && current?.id == request.operationId && current.publishedAt == null && current.createdBy == actorId && current.predecessorId == request.expectedRevisionId && current.summary == request.summary.trim() && current.body == body && current.bodyDocument == bodyDocument && current.images == request.images && current.citations == request.citations && current.sourceUrls == request.sourceUrls.distinct()) return current
        if (current?.id != request.expectedRevisionId) {
            throw ConflictException("Wiki page changed; reload before saving", "wiki_revision_conflict")
        }
        val id = repo.append(pageId, current?.id, request.summary.trim(), body, request.images, request.sourceUrls.distinct(), actorId, request.citations, request.operationId, bodyDocument)
        return repo.revision(kind, targetId, id)!!
    }

    /**
     * Publishes the latest revision after checking that its image and citation pins still match links scoped to
     * the draft.
     */
    @Transactional
    fun publish(targetType: String, targetId: UUID, revisionId: UUID, authorization: String? = null): WikiPageRevision {
        val kind = requireTarget(targetType, targetId)
        val pageId = repo.pageId(kind, targetId) ?: throw NotFoundException("Wiki page not found")
        repo.lockPage(pageId)
        val latest = repo.latest(kind, targetId) ?: throw NotFoundException("Wiki draft not found")
        if (latest.id != revisionId) throw ConflictException("Only the latest wiki revision can be published", "wiki_revision_conflict")
        media.requirePinnedImages(kind, targetId, revisionId, latest.images, authorization)
        media.requirePinnedCitations(kind, targetId, revisionId, latest.citations, authorization)
        repo.publish(pageId, revisionId)
        return repo.revision(kind, targetId, revisionId)!!
    }

    /** Validates the target and maps a country jurisdiction back to the shared country Wiki identity. */
    private fun requireTarget(targetType: String, targetId: UUID): String {
        require(targetType in setOf("country", "constitution", "jurisdiction")) { "Invalid wiki target type" }
        if (!repo.targetExists(targetType, targetId)) throw NotFoundException("Wiki target not found")
        // Existing country pages retain their identity and pinned media through either route.
        return if (targetType == "jurisdiction" && repo.targetExists("country", targetId)) "country" else targetType
    }
}
