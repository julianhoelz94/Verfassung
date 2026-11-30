package com.constitutionatlas.amendment.service

import com.constitutionatlas.amendment.ConflictException
import com.constitutionatlas.amendment.api.AmendmentChangeDto
import com.constitutionatlas.amendment.api.AmendmentChangeWriteRequest
import com.constitutionatlas.amendment.api.AmendmentDocumentDto
import com.constitutionatlas.amendment.api.AmendmentDto
import com.constitutionatlas.amendment.api.AmendmentRevisionDto
import com.constitutionatlas.amendment.api.AmendmentUnitRefDto
import com.constitutionatlas.amendment.api.AmendmentWriteRequest
import com.constitutionatlas.amendment.api.LinkTargetRequest
import com.constitutionatlas.amendment.api.RefreshReviewStatusResponse
import com.constitutionatlas.amendment.api.SuggestRequest
import com.constitutionatlas.amendment.api.SuggestResponse
import com.constitutionatlas.amendment.api.SuggestedChangeDto
import com.constitutionatlas.amendment.client.CatalogClient
import com.constitutionatlas.amendment.client.CatalogVersionRef
import com.constitutionatlas.amendment.client.ContentClient
import com.constitutionatlas.amendment.repo.AmendmentRepository
import com.constitutionatlas.amendment.repo.DraftAmendmentInsert
import com.constitutionatlas.amendment.repo.PublishedPinRow
import com.constitutionatlas.amendment.repo.RevisionInsert
import com.constitutionatlas.platform.Actor
import com.constitutionatlas.platform.HierarchicalDiff
import com.constitutionatlas.platform.NotFoundException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

// Callers: AmendmentController. Unique write/read service for change records (AMD-11).
// API: create/revision reject kind; refresh-review-status; pins unique on publish. User: "Work on Sprint 36"

private val ALLOWED_CHANGE_TYPES = setOf("added", "changed", "removed")

@Service
class AmendmentService(
    private val amendmentRepository: AmendmentRepository,
    private val contentClient: ContentClient,
    private val catalogClient: CatalogClient,
    private val publishAttempts: com.constitutionatlas.amendment.repo.ChangeRecordPublishAttemptRepository,
    private val diffReview: AmendmentDiffReviewService,
) {
    /**
     * Lists change records linking to the target version, optionally restricting the source version, and adds
     * reader links.
     */
    fun listForVersion(versionId: UUID, sourceVersionId: UUID?): List<AmendmentDto> =
        amendmentRepository.listForTargetVersion(versionId, sourceVersionId).readerLinks()

    /** Returns published change records for the constitution with links to their cited passages. */
    fun listForConstitution(constitutionId: UUID): List<AmendmentDto> =
        amendmentRepository.listPublishedForConstitution(constitutionId).readerLinks()

    /** Lists staff-visible change records, optionally filtered by publication and review status. */
    fun listStaffForConstitution(
        constitutionId: UUID,
        status: String? = null,
        reviewStatus: String? = null,
    ): List<AmendmentDto> =
        amendmentRepository.listStaffForConstitution(constitutionId, status, reviewStatus).readerLinks()

    /** Loads the public amendment revision with reader links or reports a missing amendment. */
    fun getPublishedAmendment(id: UUID): AmendmentDto =
        amendmentRepository.getPublishedAmendment(id)?.readerLinks()
            ?: throw NotFoundException("amendment not found")

    /** Returns the latest revision and staff-only fields, including changes that have yet to be published. */
    fun getStaffAmendment(id: UUID): AmendmentDto {
        val tipRevisionId =
            amendmentRepository.findTipRevisionId(id)
                ?: throw NotFoundException("amendment not found")
        return amendmentRepository.getAmendmentDtoForRevision(id, tipRevisionId, includeStaff = true)?.readerLinks()
            ?: throw NotFoundException("amendment not found")
    }

    /** Lists published amendments affecting the article number within this constitution, with links to their passages. */
    fun listForArticle(constitutionId: UUID, articleNumber: String): List<AmendmentDto> =
        amendmentRepository.listForArticle(constitutionId, articleNumber).readerLinks()

    /** Loads the revision history and adds reader links for each revision's change rows. */
    fun listRevisions(amendmentId: UUID): List<AmendmentRevisionDto> {
        if (!amendmentRepository.amendmentExists(amendmentId)) {
            throw NotFoundException("amendment not found")
        }
        val link = referenceLinker()
        return amendmentRepository.listRevisions(amendmentId).map { it.copy(changes = it.changes.readerLinks(link)) }
    }

    /**
     * Creates a draft with its first revision and validated change rows. A matching publication attempt returns
     * the reserved revision.
     */
    @Transactional
    fun createAmendment(constitutionId: UUID, request: AmendmentWriteRequest, actor: Actor): AmendmentDto {
        val requestHash = java.security.MessageDigest.getInstance("SHA-256").digest(request.toString().toByteArray()).joinToString("") { "%02x".format(it) }
        request.publishAttemptId?.let { attempt ->
            publishAttempts.lock(attempt)
            publishAttempts.find(attempt)?.let { existing ->
                if (existing.constitutionId != constitutionId || existing.requestHash != requestHash) throw ConflictException("Publish attempt payload changed")
                return amendmentRepository.getAmendmentDtoForRevision(existing.amendmentId, existing.revisionId, includeStaff = true)?.readerLinks() ?: throw NotFoundException("Reserved change record missing")
            }
        }
        rejectKind(request.kind)
        val comment = normalizeComment(request.comment)
        val documents = normalizeDocuments(request.documents)
        validateChanges(request.changes.map { it.changeType })
        val changes = validateChangeRefs(constitutionId, request.sourceVersionId, request.targetVersionId, request.changes, allowDraftTarget = true)
        val amendmentId = UUID.randomUUID()
        val revisionId = UUID.randomUUID()
        amendmentRepository.insertDraftAmendment(
            DraftAmendmentInsert(
                id = amendmentId,
                constitutionId = constitutionId,
                title = request.title.trim(),
                comment = comment,
            ),
        )
        amendmentRepository.insertRevision(
            RevisionInsert(
                id = revisionId,
                amendmentId = amendmentId,
                predecessorRevisionId = null,
                title = request.title.trim(),
                comment = comment,
                documents = documents,
                enactedOn = request.enactedOn,
                effectiveOn = request.effectiveOn,
                sourceVersionId = request.sourceVersionId,
                targetVersionId = request.targetVersionId,
                createdBy = actor.id,
            ),
        )
        amendmentRepository.insertChanges(revisionId, changes)
        request.publishAttemptId?.let { publishAttempts.insert(it, constitutionId, amendmentId, revisionId, requestHash) }
        return amendmentRepository.getAmendmentDtoForRevision(amendmentId, revisionId, includeStaff = true)?.readerLinks()
            ?: throw IllegalStateException("created amendment not readable")
    }

    /**
     * Appends a successor to the locked revision tip, inheriting omitted snapshot pins and rejecting a branch in
     * the revision chain.
     */
    @Transactional
    fun appendRevision(amendmentId: UUID, request: AmendmentWriteRequest, actor: Actor): AmendmentDto {
        rejectKind(request.kind)
        amendmentRepository.lockAmendment(amendmentId)
        if (!amendmentRepository.amendmentExists(amendmentId)) {
            throw NotFoundException("amendment not found")
        }
        val comment = normalizeComment(request.comment)
        val documents = normalizeDocuments(request.documents)
        validateChanges(request.changes.map { it.changeType })
        val currentTipId = amendmentRepository.findTipRevisionId(amendmentId)
            ?: throw IllegalStateException("amendment has no revisions")
        val currentTip = amendmentRepository.getAmendmentDtoForRevision(amendmentId, currentTipId, includeStaff = true)
            ?: throw IllegalStateException("amendment tip not readable")
        val sourceVersionId = request.sourceVersionId ?: currentTip.sourceVersionId
        val targetVersionId = request.targetVersionId ?: currentTip.targetVersionId
        val changes = validateChangeRefs(currentTip.constitutionId, sourceVersionId, targetVersionId, request.changes)
        val tipRevisionId = currentTipId
        val revisionId = UUID.randomUUID()
        try {
            amendmentRepository.insertRevision(
                RevisionInsert(
                    id = revisionId,
                    amendmentId = amendmentId,
                    predecessorRevisionId = tipRevisionId,
                    title = request.title.trim(),
                    comment = comment,
                    documents = documents,
                    enactedOn = request.enactedOn,
                    effectiveOn = request.effectiveOn,
                    sourceVersionId = sourceVersionId,
                    targetVersionId = targetVersionId,
                    createdBy = actor.id,
                ),
            )
        } catch (_: DataIntegrityViolationException) {
            throw ConflictException("revision would branch the chain")
        }
        amendmentRepository.insertChanges(revisionId, changes)
        return amendmentRepository.getAmendmentDtoForRevision(amendmentId, revisionId, includeStaff = true)?.readerLinks()
            ?: throw IllegalStateException("appended revision not readable")
    }

    /** Publishes the current revision using the normal snapshot review requirements. */
    @Transactional
    fun publishAmendment(amendmentId: UUID): AmendmentDto = publishAmendment(amendmentId, quoteReviewConfirmed = false)

    /**
     * Checks review completion when required and validates exact change references before publishing the locked
     * tip. Conflicting published pins raise a conflict.
     */
    private fun publishAmendment(amendmentId: UUID, quoteReviewConfirmed: Boolean): AmendmentDto {
        amendmentRepository.lockAmendment(amendmentId)
        if (!amendmentRepository.amendmentExists(amendmentId)) {
            throw NotFoundException("amendment not found")
        }
        val tipRevisionId =
            amendmentRepository.findTipRevisionId(amendmentId)
                ?: throw IllegalStateException("amendment has no revisions")
        val status = amendmentRepository.getAmendmentStatus(amendmentId)
        val publishedRevisionId = amendmentRepository.getPublishedRevisionId(amendmentId)
        if (status == "published" && publishedRevisionId == tipRevisionId) {
            throw ConflictException("amendment already published at this revision")
        }
        val tip = amendmentRepository.getAmendmentDtoForRevision(amendmentId, tipRevisionId, includeStaff = true)
            ?: throw IllegalStateException("amendment tip not readable")
        // A record opened against two snapshots (or with exact draft links) uses candidate review.
        // Source-only records represent a legal-successor transition and receive their target later.
        if (!quoteReviewConfirmed && tip.sourceVersionId != null && tip.targetVersionId != null && amendmentRepository.initialRevisionUsesSnapshotReview(amendmentId)) {
            diffReview.requireComplete(amendmentId)
        }
        if (tip.changes.any { it.beforeRef != null || it.afterRef != null || it.pendingAfterLogicalId != null }) {
            require(tip.changes.all { it.beforeRef != null || it.afterRef != null || it.pendingAfterLogicalId != null }) {
                "Every change needs an exact unit selection when this record uses exact links"
            }
        }
        validateChangeRefs(
            tip.constitutionId,
            tip.sourceVersionId,
            tip.targetVersionId,
            tip.changes.map { change ->
                AmendmentChangeWriteRequest(
                    articleNumber = change.articleNumber,
                    changeType = change.changeType,
                    note = change.note,
                    nodeId = change.nodeId,
                    beforeRef = change.beforeRef,
                    afterRef = change.afterRef,
                    pendingAfterLogicalId = change.pendingAfterLogicalId,
                    linkReviewReason = change.linkReviewReason,
                )
            },
        )
        try {
            amendmentRepository.publishAmendment(amendmentId, tipRevisionId)
        } catch (ex: DataIntegrityViolationException) {
            throw pinConflict(ex)
        }
        return amendmentRepository.getPublishedAmendment(amendmentId)?.readerLinks()
            ?: throw IllegalStateException("published amendment not readable")
    }

    /**
     * Republishes the currently published record with pins resolved against the live catalog tips.
     * A later staff draft is kept in history but never becomes public: the new revision copies only
     * the published record and is appended after the current tip before publication.
     */
    @Transactional
    fun confirmQuotes(amendmentId: UUID, actor: Actor): AmendmentDto {
        if (!amendmentRepository.amendmentExists(amendmentId)) {
            throw NotFoundException("amendment not found")
        }
        val publishedRevisionId = amendmentRepository.getPublishedRevisionId(amendmentId)
            ?: throw ConflictException("only a published amendment can confirm quotes")
        amendmentRepository.findTipRevisionId(amendmentId)
            ?: throw IllegalStateException("amendment has no revisions")
        val published = amendmentRepository.getAmendmentDtoForRevision(amendmentId, publishedRevisionId, includeStaff = true)
            ?: throw IllegalStateException("published amendment not readable")
        val sourceVersionId = published.sourceVersionId?.let(::liveTip)
        val targetVersionId = published.targetVersionId?.let(::liveTip)
        appendRevision(
            amendmentId,
            AmendmentWriteRequest(
                title = published.title,
                comment = published.comment,
                documents = published.documents,
                enactedOn = published.enactedOn,
                effectiveOn = published.effectiveOn,
                sourceVersionId = sourceVersionId,
                targetVersionId = targetVersionId,
                changes = published.changes.map { change ->
                    AmendmentChangeWriteRequest(
                        articleNumber = change.articleNumber,
                        changeType = change.changeType,
                        note = change.note,
                        articleId = change.articleId,
                        nodeId = change.nodeId,
                        changedOn = change.changedOn,
                        effectiveOn = change.effectiveOn,
                        amendingLawTitle = change.amendingLawTitle,
                        amendingLawCitation = change.amendingLawCitation,
                        beforeRef = change.beforeRef?.forVersion(sourceVersionId),
                        afterRef = change.afterRef?.forVersion(targetVersionId),
                        linkReviewReason = change.linkReviewReason,
                    )
                },
            ),
            actor,
        )
        // The publisher's flagged-record action attests to the displayed live quotes for this new revision.
        return publishAmendment(amendmentId, quoteReviewConfirmed = true)
    }

    /** Marks the amendment withdrawn, clears its published-tip flags and returns the latest staff-visible revision. */
    @Transactional
    fun withdrawAmendment(amendmentId: UUID): AmendmentDto {
        if (!amendmentRepository.amendmentExists(amendmentId)) {
            throw NotFoundException("amendment not found")
        }
        amendmentRepository.withdrawAmendment(amendmentId)
        val tipRevisionId =
            amendmentRepository.findTipRevisionId(amendmentId)
                ?: throw IllegalStateException("amendment has no revisions")
        return amendmentRepository.getAmendmentDtoForRevision(amendmentId, tipRevisionId, includeStaff = true)?.readerLinks()
            ?: throw IllegalStateException("withdrawn amendment not readable")
    }

    /** Adds a revision that links the existing change record to the target snapshot and resolves its change rows. */
    @Transactional
    fun linkTarget(amendmentId: UUID, request: LinkTargetRequest, actor: Actor): AmendmentDto {
        val status = amendmentRepository.getAmendmentStatus(amendmentId)
            ?: throw NotFoundException("amendment not found")
        if (status != "draft" && status != "published") {
            throw IllegalArgumentException("only draft or published amendments can be linked to a snapshot")
        }
        val tipRevisionId =
            amendmentRepository.findTipRevisionId(amendmentId)
                ?: throw IllegalStateException("amendment has no revisions")
        val tip =
            amendmentRepository.getAmendmentDtoForRevision(amendmentId, tipRevisionId, includeStaff = true)
                ?: throw IllegalStateException("amendment tip not readable")
        val sourceVersionId = request.sourceVersionId ?: tip.sourceVersionId
        return appendRevision(
            amendmentId,
            AmendmentWriteRequest(
                title = tip.title,
                comment = tip.comment,
                documents = tip.documents,
                enactedOn = tip.enactedOn,
                effectiveOn = tip.effectiveOn,
                sourceVersionId = sourceVersionId,
                targetVersionId = request.targetVersionId,
                changes = linkedChanges(tip, sourceVersionId, request.targetVersionId),
            ),
            actor,
        )
    }

    /** Preserves exact-selection and legacy-diff phases inside the existing link transaction. */
    private fun linkedChanges(tip: AmendmentDto, sourceVersionId: UUID?, targetVersionId: UUID): List<AmendmentChangeWriteRequest> =
        AmendmentLinkedChanges(contentClient).link(tip, sourceVersionId, targetVersionId)

    /**
     * Compares distinct source and target snapshots, returning suggested change rows, hierarchical diff
     * candidates and settings impact.
     */
    fun suggest(request: SuggestRequest): SuggestResponse {
        if (request.sourceVersionId == request.targetVersionId) {
            throw IllegalArgumentException("sourceVersionId and targetVersionId must differ")
        }
        val link = referenceLinker()
        val sourceTree = contentClient.listArticles(request.sourceVersionId)
        val targetTree = contentClient.listArticles(request.targetVersionId)
        val hierarchical = AmendmentDiff.hierarchical(request.sourceVersionId, sourceTree, request.targetVersionId, targetTree, contentClient.settingsRevisionId(request.sourceVersionId), contentClient.settingsRevisionId(request.targetVersionId))
        val changes = AmendmentDiff.diff(AmendmentDiff.flatten(sourceTree), AmendmentDiff.flatten(targetTree))
        return SuggestResponse(
            changes =
            changes.map { change ->
                SuggestedChangeDto(
                    articleNumber = change.node.articleNumber,
                    changeType = change.type,
                    note = AmendmentChangeProjection.noteFor(change),
                    nodeId = change.node.id,
                    articleId = change.node.articleId,
                    beforeRef = change.before?.let { AmendmentChangeProjection.toRef(request.sourceVersionId, it, link) },
                    afterRef = if (change.type == "removed") null else AmendmentChangeProjection.toRef(request.targetVersionId, change.node, link),
                    ambiguous = change.ambiguous,
                )
            },
            diffItems = hierarchical.items,
            algorithmVersion = HierarchicalDiff.ALGORITHM_VERSION,
            settingsImpact = hierarchical.settingsImpact,
        )
    }

    /**
     * Flags published amendments whose reviewed pin for the requested legal version differs from its current
     * editorial tip.
     */
    fun refreshReviewStatus(constitutionId: UUID, legalVersionId: UUID): RefreshReviewStatusResponse {
        val requested = catalogClient.getVersion(legalVersionId)
            ?: throw IllegalArgumentException("unknown legalVersionId")
        val requestedConstitutionId = requested.constitutionId
        if (requestedConstitutionId != null && requestedConstitutionId != constitutionId) {
            throw IllegalArgumentException("legalVersionId does not belong to this constitution")
        }
        val legalId = requested.legalVersionId ?: requested.id
        val liveTip = requested.currentVersionId ?: requested.id
        val cache = HashMap<UUID, CatalogVersionRef?>()
        cache[legalVersionId] = requested

        /** Caches catalog lookups, including misses, while checking this register refresh. */
        fun version(id: UUID): CatalogVersionRef? {
            if (id in cache) {
                return cache[id]
            }
            val loaded = catalogClient.getVersion(id)
            cache[id] = loaded
            return loaded
        }
        val flagged = amendmentRepository.listPublishedPins(constitutionId)
            .filter { row -> pinStaleForLegal(row, legalId, liveTip, ::version) }
            .map { it.amendmentId }
        amendmentRepository.markNeedsReview(flagged)
        return RefreshReviewStatusResponse(flaggedAmendmentIds = flagged)
    }

    /** Checks whether either reviewed snapshot pin is stale for this legal version. */
    private fun pinStaleForLegal(
        row: PublishedPinRow,
        legalId: UUID,
        liveTip: UUID,
        version: (UUID) -> CatalogVersionRef?,
    ): Boolean =
        pinStale(row.reviewedSourceTipId, legalId, liveTip, version) ||
            pinStale(row.reviewedTargetTipId, legalId, liveTip, version)

    /** Resolves the quoted version to its current editorial tip, falling back to the version itself. */
    private fun liveTip(versionId: UUID): UUID {
        val version = catalogClient.getVersion(versionId)
            ?: throw IllegalArgumentException("unknown quoted version")
        return version.currentVersionId ?: version.id
    }

    /** Treats a pin as stale only when it resolves to this legal version and differs from the live tip. */
    private fun pinStale(
        pin: UUID?,
        legalId: UUID,
        liveTip: UUID,
        version: (UUID) -> CatalogVersionRef?,
    ): Boolean {
        if (pin == null || pin == liveTip) {
            return false
        }
        val snapshot = version(pin) ?: return false
        val pinLegal = snapshot.legalVersionId ?: snapshot.id
        return pinLegal == legalId
    }

    /** Rejects the unsupported kind field on amendment writes. */
    private fun rejectKind(kind: String?) {
        if (kind != null) {
            throw IllegalArgumentException("kind is not accepted")
        }
    }

    /** Trims the supplied comment and represents a missing comment as empty text. */
    private fun normalizeComment(comment: String?): String = comment?.trim().orEmpty()

    /** Trims document references and requires at least one of URL, file ID or label per entry. */
    private fun normalizeDocuments(documents: List<AmendmentDocumentDto>): List<AmendmentDocumentDto> =
        documents.map { document ->
            val url = document.url?.trim()?.ifBlank { null }
            val fileId = document.fileId?.trim()?.ifBlank { null }
            val label = document.label?.trim()?.ifBlank { null }
            if (url == null && fileId == null && label == null) {
                throw IllegalArgumentException("each document needs url, fileId, or label")
            }
            AmendmentDocumentDto(url = url, fileId = fileId, label = label)
        }

    /** Requires each change to be classified as added, changed or removed. */
    private fun validateChanges(changeTypes: List<String>) {
        changeTypes.forEach { type ->
            if (type !in ALLOWED_CHANGE_TYPES) {
                throw IllegalArgumentException("changeType must be added, changed, or removed")
            }
        }
    }

    /** Maps published source and target uniqueness failures to their corresponding amendment conflicts. */
    private fun pinConflict(ex: DataIntegrityViolationException): ConflictException {
        val message = ex.mostSpecificCause.message.orEmpty()
        return when {
            "published_source_pin" in message ->
                ConflictException("source snapshot already has a published change record", "source_pin_taken")
            "published_target_pin" in message ->
                ConflictException("target snapshot already has a published change record", "target_pin_taken")
            else -> ConflictException("amendment conflict")
        }
    }

    /** Uses a fresh owner cache for each response; Catalog outages leave only links unavailable. */
    private fun referenceLinker(): (AmendmentUnitRefDto) -> String? = AmendmentReaderLinks(catalogClient)::link

    /** Adds deep links to the before and after references on each change using the supplied resolver. */
    private fun List<AmendmentChangeDto>.readerLinks(link: (AmendmentUnitRefDto) -> String?): List<AmendmentChangeDto> = map { change ->
        change.copy(beforeRef = change.beforeRef?.let { it.copy(deepLink = link(it)) }, afterRef = change.afterRef?.let { it.copy(deepLink = link(it)) })
    }

    /** Adds reader links across all amendments with one lookup cache for the response. */
    private fun List<AmendmentDto>.readerLinks(): List<AmendmentDto> {
        val link = referenceLinker()
        return map { it.copy(changes = it.changes.readerLinks(link)) }
    }

    /** Adds reader links to the changes in a single amendment response. */
    private fun AmendmentDto.readerLinks(): AmendmentDto = copy(changes = changes.readerLinks(referenceLinker()))

    /**
     * Keeps the reference's logical identity for another version while clearing snapshot-specific IDs and
     * display fields.
     */
    private fun AmendmentUnitRefDto.forVersion(versionId: UUID?): AmendmentUnitRefDto = copy(
        versionId = versionId,
        occurrenceId = null,
        rootOccurrenceId = null,
        revisionId = null,
        constitutionId = null,
        kind = null,
        label = null,
        breadcrumbs = emptyList(),
        text = null,
        deepLink = null,
    )

    /** Resolves and validates exact links before any write while retaining request-local duplicates. */
    private fun validateChangeRefs(
        constitutionId: UUID,
        sourceVersionId: UUID?,
        targetVersionId: UUID?,
        changes: List<AmendmentChangeWriteRequest>,
        allowDraftTarget: Boolean = false,
    ): List<AmendmentChangeWriteRequest> =
        AmendmentChangeReferences(contentClient).validate(constitutionId, sourceVersionId, targetVersionId, changes, allowDraftTarget)
}
