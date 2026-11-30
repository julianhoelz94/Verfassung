package com.constitutionatlas.editor.api

import com.constitutionatlas.platform.Actor
import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue
import java.time.Instant
import java.util.UUID

/** Tests for the administrator role in the authenticated actor's roles. */
fun Actor.isAdmin(): Boolean = "admin" in roles

/** Allows editors and administrators to edit drafts. */
fun Actor.canEdit(): Boolean = isAdmin() || "editor" in roles

/** Allows reviewers and administrators to review drafts. */
fun Actor.canReview(): Boolean = isAdmin() || "reviewer" in roles

/** Allows publishers and administrators to publish drafts. */
fun Actor.canPublish(): Boolean = isAdmin() || "publisher" in roles

/** Tests whether the actor has an editing, reviewing or publishing role. */
fun Actor.isEditorial(): Boolean = canEdit() || canReview() || canPublish()

enum class EditSessionStatus {
    OPEN,
    REVIEWING,
    APPROVED,
    PUBLISHED,
    DISCARDED,
    ;

    /** Returns the lowercase session status used in JSON and database records. */
    @JsonValue
    fun toJson(): String = name.lowercase()

    companion object {
        val inProgress: List<EditSessionStatus> = listOf(OPEN, REVIEWING, APPROVED)

        /** Resolves a stored status case-insensitively and rejects unknown values. */
        fun fromDb(value: String): EditSessionStatus =
            entries.find { it.toJson() == value.lowercase() }
                ?: throw IllegalArgumentException("Unknown session status '$value'")

        /** Parses a wire status using the same rules as persisted session state. */
        @JvmStatic
        @JsonCreator
        fun fromJson(value: String): EditSessionStatus = fromDb(value)
    }
}

data class SessionArchiveRequest(val archived: Boolean)

data class CreateSessionRequest(
    val versionId: UUID,
    val hopKind: String? = null,
)

data class SaveDraftRequest(
    val articleId: UUID?,
    val title: String?,
    val body: String?,
)

data class PublishRequest(
    val hopKind: String,
    val amendmentId: UUID? = null,
    val comment: String? = null,
    val changeRecord: ChangeRecordRequest? = null,
    val sourceEvidenceRevision: Int? = null,
)

data class ChangeRecordRequest(
    val title: String,
    val comment: String,
    val documents: List<ChangeRecordDocument> = emptyList(),
    val changes: List<ChangeRecordChange> = emptyList(),
    val publishAttemptId: UUID? = null,
    val sourceVersionId: UUID? = null,
)

data class ChangeRecordChange(
    val articleId: UUID,
    val articleNumber: String,
    val changeType: String = "changed",
    val note: String? = null,
    val beforeRef: ChangeRecordUnitRef? = null,
    val afterRef: ChangeRecordUnitRef? = null,
    val linkReviewReason: String? = null,
    val pendingAfterLogicalId: UUID? = null,
    val id: UUID? = null,
    val amendmentChangeId: UUID? = null,
)

data class ChangeRecordUnitRef(
    val logicalId: UUID,
    val versionId: UUID? = null,
    val occurrenceId: UUID? = null,
    val rootOccurrenceId: UUID? = null,
    val revisionId: UUID? = null,
    val unitKind: String? = null,
)

data class ChangeRecordDocument(
    val url: String? = null,
    val fileId: String? = null,
    val label: String? = null,
)

data class PublishDetailsRequest(
    val comment: String? = null,
    val changeRecord: ChangeRecordRequest? = null,
)

data class EditSessionDto(
    val id: UUID,
    val actorId: UUID,
    val versionId: UUID,
    val status: EditSessionStatus,
    val revisionCount: Int,
    val hopKind: String? = null,
)

data class EditSessionSummaryDto(
    val id: UUID,
    val versionId: UUID,
    val status: EditSessionStatus,
    val openedBy: UUID,
    val openedAt: Instant,
    val updatedAt: Instant,
    val changedArticleCount: Int,
    val hopKind: String? = null,
)

data class DraftArticleDto(
    val articleId: UUID,
    val title: String,
    val body: String,
)

enum class SearchIndexStatus {
    PENDING,
    READY,
    FAILED,
    ;

    /** Returns the lowercase search indexing status for the draft preview. */
    @JsonValue
    fun toJson(): String = name.lowercase()
}

data class DraftPreviewDto(
    val session: EditSessionDto,
    val latestSnapshot: String?,
    val drafts: List<DraftArticleDto> = emptyList(),
    val publicContentUpdated: Boolean? = null,
    val sourceVersionId: UUID? = null,
    val newVersionId: UUID? = null,
    val newVersionLabel: String? = null,
    val searchIndexStatus: SearchIndexStatus? = null,
    val publishComment: String? = null,
    val changeRecord: ChangeRecordRequest? = null,
    val amendmentStatus: SearchIndexStatus? = null,
    val unitMapping: Map<String, String>? = null,
    val sourceGeneration: Long? = null,
    val settingsRevisionId: UUID? = null,
    val sourceEvidenceRevisions: List<SourceEvidenceRevisionDto> = emptyList(),
    val sourceEvidenceDecisions: List<SourceEvidenceDecisionDto> = emptyList(),
)
