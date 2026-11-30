package com.constitutionatlas.editor.api

import com.constitutionatlas.editor.service.EditorService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
class EditorController(private val editorService: EditorService) {
    /** Opens or resumes the caller's editing session for the requested version and hop kind. */
    @PostMapping("/edit-sessions")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: CreateSessionRequest,
    ): EditSessionDto = editorService.createSession(authorization, request)

    /** Pages session summaries by owner, status, version and archive state. */
    @GetMapping("/edit-sessions")
    fun list(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) openedBy: String?,
        @RequestParam(required = false) versionId: UUID?,
        @RequestParam(defaultValue = "100") limit: Int,
        @RequestParam(defaultValue = "0") offset: Int,
        @RequestParam(defaultValue = "false") archived: Boolean,
    ): List<EditSessionSummaryDto> = editorService.listSessions(authorization, status, openedBy, versionId, limit, offset, archived)

    /** Archives or restores a published session owned by the caller. */
    @PostMapping("/edit-sessions/{sessionId}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun archive(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable sessionId: UUID,
        @RequestBody request: SessionArchiveRequest,
    ) = editorService.archive(authorization, sessionId, request.archived)

    /** Discards the caller's draft session. */
    @DeleteMapping("/edit-sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun discard(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable sessionId: UUID,
    ) = editorService.discard(authorization, sessionId)

    /** Returns draft content and workflow state for a session the caller may inspect. */
    @GetMapping("/edit-sessions/{sessionId}")
    fun preview(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable sessionId: UUID,
    ): DraftPreviewDto = editorService.preview(authorization, sessionId)

    /** Saves an article edit and returns the resulting draft preview. */
    @PostMapping("/edit-sessions/{sessionId}/saves")
    fun save(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable sessionId: UUID,
        @RequestBody request: SaveDraftRequest,
    ): DraftPreviewDto = editorService.save(authorization, sessionId, request)

    /** Submits the session for review against the supplied source evidence revision. */
    @PostMapping("/edit-sessions/{sessionId}/review")
    fun review(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable sessionId: UUID,
        @RequestBody(required = false) request: SourceEvidenceReviewRequest?,
    ): DraftPreviewDto = editorService.submitReview(authorization, sessionId, request?.sourceEvidenceRevision)

    /** Appends an evidence correction to the session with its reason and expected revision. */
    @PostMapping("/edit-sessions/{sessionId}/source-evidence")
    fun saveSourceEvidence(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable sessionId: UUID,
        @RequestBody request: SaveSourceEvidenceRequest,
    ): DraftPreviewDto = editorService.saveSourceEvidence(authorization, sessionId, request)

    /** Records a reviewer's request to revise the specified evidence revision. */
    @PostMapping("/edit-sessions/{sessionId}/source-evidence/changes-requested")
    fun requestSourceEvidenceChanges(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable sessionId: UUID,
        @RequestBody request: SourceEvidenceChangesRequest,
    ): DraftPreviewDto = editorService.requestSourceEvidenceChanges(authorization, sessionId, request)

    /** Approves a reviewed draft and returns its updated workflow state. */
    @PostMapping("/edit-sessions/{sessionId}/approval")
    fun approve(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable sessionId: UUID,
        @RequestBody(required = false) request: SourceEvidenceReviewRequest?,
    ): DraftPreviewDto = editorService.approve(authorization, sessionId, request?.sourceEvidenceRevision)

    /** Saves the legal change record or editorial correction comment needed for publication. */
    @PostMapping("/edit-sessions/{sessionId}/publish-details")
    fun savePublishDetails(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable sessionId: UUID,
        @RequestBody request: PublishDetailsRequest,
    ): DraftPreviewDto = editorService.savePublishDetails(authorization, sessionId, request)

    /** Publishes an approved session and returns its preview with publication details. */
    @PostMapping("/edit-sessions/{sessionId}/publish")
    fun publish(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable sessionId: UUID,
        @RequestBody request: PublishRequest,
    ): DraftPreviewDto = editorService.publish(authorization, sessionId, request)
}
