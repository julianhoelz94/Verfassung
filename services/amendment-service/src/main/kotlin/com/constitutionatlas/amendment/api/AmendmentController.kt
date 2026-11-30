package com.constitutionatlas.amendment.api

import com.constitutionatlas.amendment.GoneException
import com.constitutionatlas.amendment.client.WriteAccess
import com.constitutionatlas.amendment.service.AmendmentDiffDecisionWrite
import com.constitutionatlas.amendment.service.AmendmentDiffReviewService
import com.constitutionatlas.amendment.service.AmendmentDiffReviewState
import com.constitutionatlas.amendment.service.AmendmentService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// Callers: HTTP via Caddy /api/amendment. Unique REST controller for amendment-service.
// API: GET ?reviewStatus=needs_review; POST .../refresh-review-status. User: "Work on Sprint 36"
@RestController
class AmendmentController(
    private val amendmentService: AmendmentService,
    private val diffReview: AmendmentDiffReviewService,
    private val writeAccess: WriteAccess,
) {
    /**
     * Lists published amendments by default. Staff can use `status=all` to include drafts and withdrawn
     * records. A quote-review filter also includes all states unless staff request `status=published`.
     */
    @GetMapping("/constitutions/{constitutionId}/amendments")
    fun listForConstitution(
        @PathVariable constitutionId: UUID,
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) reviewStatus: String?,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): List<AmendmentDto> {
        val statusFilter = status?.trim()?.ifBlank { null }
        val reviewFilter = reviewStatus?.trim()?.ifBlank { null }
        if (reviewFilter != null) {
            if (reviewFilter != "ok" && reviewFilter != "needs_review") {
                throw IllegalArgumentException("reviewStatus must be ok or needs_review")
            }
            val staffStatus = when (statusFilter) {
                null, "all" -> null
                "published" -> "published"
                else -> throw IllegalArgumentException("status must be published or all")
            }
            writeAccess.requireStaffAmendment(authorization)
            return amendmentService.listStaffForConstitution(constitutionId, staffStatus, reviewFilter)
        }
        if (statusFilter == null || statusFilter == "published") {
            return amendmentService.listForConstitution(constitutionId)
        }
        if (statusFilter != "all") {
            throw IllegalArgumentException("status must be published or all")
        }
        writeAccess.requireStaffAmendment(authorization)
        return amendmentService.listStaffForConstitution(constitutionId)
    }

    /** Returns the staff view when authorized and the published revision for public readers. */
    @GetMapping("/amendments/{id}")
    fun getAmendment(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): AmendmentDto {
        if (writeAccess.staffActorOrNull(authorization) != null) {
            return amendmentService.getStaffAmendment(id)
        }
        return amendmentService.getPublishedAmendment(id)
    }

    /** Returns an amendment's revision history after checking staff access. */
    @GetMapping("/amendments/{id}/revisions")
    fun listRevisions(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): List<AmendmentRevisionDto> {
        writeAccess.requireStaffAmendment(authorization)
        return amendmentService.listRevisions(id)
    }

    /**
     * Returns ancestor IDs from oldest to newest, ending at the requested revision. Public callers may
     * request only the currently published revision.
     */
    @GetMapping("/amendments/{id}/revisions/{revisionId}/ancestry")
    fun revisionAncestry(
        @PathVariable id: UUID,
        @PathVariable revisionId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): List<UUID> {
        if (writeAccess.staffActorOrNull(authorization) == null) {
            val published = amendmentService.getPublishedAmendment(id)
            if (published.publishedRevisionId != revisionId) throw com.constitutionatlas.platform.NotFoundException("Revision not found")
        }
        val byId = amendmentService.listRevisions(id).associateBy { it.id }
        val ancestry = mutableListOf<UUID>()
        var cursor: UUID? = revisionId
        while (cursor != null) {
            val revision = byId[cursor] ?: throw com.constitutionatlas.platform.NotFoundException("Revision not found")
            ancestry.add(cursor)
            cursor = revision.predecessorRevisionId
        }
        return ancestry.asReversed()
    }

    /** Refreshes the pinned comparison and returns its candidate decisions to amendment staff. */
    @GetMapping("/amendments/{id}/diff-review")
    fun diffReview(@PathVariable id: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): AmendmentDiffReviewState {
        writeAccess.requireStaffAmendment(authorization)
        return diffReview.refresh(id)
    }

    /** Saves a staff member's diff decision and passes their review privileges to the decision validator. */
    @PostMapping("/amendments/{id}/diff-review/decisions")
    fun decide(@PathVariable id: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?, @RequestBody request: AmendmentDiffDecisionWrite): AmendmentDiffReviewState {
        val actor = writeAccess.requireStaffAmendment(authorization)
        return diffReview.decide(id, request, "reviewer" in actor.roles || "publisher" in actor.roles || "admin" in actor.roles)
    }

    /** Lists published amendments targeting this version, optionally restricting the source version. */
    @GetMapping("/versions/{versionId}/amendments")
    fun listForVersion(
        @PathVariable versionId: UUID,
        @RequestParam(required = false) sourceVersionId: UUID?,
    ): List<AmendmentDto> = amendmentService.listForVersion(versionId, sourceVersionId)

    /** Returns published changes to the numbered article within the specified constitution. */
    @GetMapping("/amendments")
    fun listForArticle(
        @RequestParam constitutionId: UUID,
        @RequestParam articleNumber: String,
    ): List<AmendmentDto> = amendmentService.listForArticle(constitutionId, articleNumber)

    /** Creates a draft for the authenticated writer or returns the reserved revision for a matching retry. */
    @PostMapping("/constitutions/{constitutionId}/amendments")
    @ResponseStatus(HttpStatus.CREATED)
    fun createAmendment(
        @PathVariable constitutionId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: AmendmentWriteRequest,
    ): AmendmentDto {
        val actor = writeAccess.requireAmendmentDraftWriter(authorization)
        return amendmentService.createAmendment(constitutionId, request, actor)
    }

    /** Rechecks the constitution's published amendments against the requested legal version's current tip. */
    @PostMapping("/constitutions/{constitutionId}/amendments/refresh-review-status")
    fun refreshReviewStatus(
        @PathVariable constitutionId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: RefreshReviewStatusRequest,
    ): RefreshReviewStatusResponse {
        writeAccess.requireAmendmentReviewRefresh(authorization)
        return amendmentService.refreshReviewStatus(constitutionId, request.legalVersionId)
    }

    /** Appends the draft writer's proposed revision to the existing amendment. */
    @PostMapping("/amendments/{id}/revisions")
    fun appendRevision(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: AmendmentWriteRequest,
    ): AmendmentDto {
        val actor = writeAccess.requireAmendmentDraftWriter(authorization)
        return amendmentService.appendRevision(id, request, actor)
    }

    /** Publishes the amendment's revision after checking publisher access. */
    @PostMapping("/amendments/{id}/publish")
    fun publishAmendment(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): AmendmentDto {
        writeAccess.requireAmendmentPublisher(authorization)
        return amendmentService.publishAmendment(id)
    }

    /**
     * Copies the last published amendment revision, updates its quote references to the current tips
     * and publishes the confirmed revision.
     */
    @PostMapping("/amendments/{id}/confirm-quotes")
    fun confirmQuotes(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): AmendmentDto {
        val actor = writeAccess.requireAmendmentPublisher(authorization)
        return amendmentService.confirmQuotes(id, actor)
    }

    /** Withdraws the amendment from public listings after checking publisher access. */
    @PostMapping("/amendments/{id}/withdraw")
    fun withdrawAmendment(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): AmendmentDto {
        writeAccess.requireAmendmentPublisher(authorization)
        return amendmentService.withdrawAmendment(id)
    }

    /** Appends a revision linking a draft or published amendment to the requested target snapshot. */
    @PostMapping("/amendments/{id}/link-target")
    fun linkTarget(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: LinkTargetRequest,
    ): AmendmentDto {
        val actor = writeAccess.requireAmendmentLinker(authorization)
        return amendmentService.linkTarget(id, request, actor)
    }

    /** Compares two versions and returns suggested amendment changes to an authorized writer. */
    @PostMapping("/amendments/suggest")
    fun suggest(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: SuggestRequest,
    ): SuggestResponse {
        writeAccess.requireAmendmentWriter(authorization)
        return amendmentService.suggest(request)
    }

    /**
     * Removed in ED-6. Use the amendment write API.
     */
    @PostMapping("/transitions")
    fun recordTransition(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: TransitionRequest,
    ): AmendmentDto {
        writeAccess.requireAmendmentWriter(authorization)
        throw GoneException("use the amendment write API")
    }
}
