package com.constitutionatlas.amendment.client

import com.constitutionatlas.platform.Actor
import com.constitutionatlas.platform.ForbiddenException
import com.constitutionatlas.platform.IdentityClient
import org.springframework.stereotype.Component

/** Checks general amendment write access, including the content:write and amendment:write scopes. */
fun Actor.canWriteAmendments(): Boolean =
    "admin" in roles ||
        "editor" in roles ||
        "publisher" in roles ||
        "content:write" in scopes ||
        "amendment:write" in scopes

/** Allows draft changes for editors, publishers, administrators and actors with amendment:write scope. */
fun Actor.canWriteAmendmentDrafts(): Boolean = "admin" in roles || "editor" in roles || "publisher" in roles || "amendment:write" in scopes

/** Allows publication by a publisher, administrator or actor with amendment:publish scope. */
fun Actor.canPublishAmendments(): Boolean = "admin" in roles || "publisher" in roles || "amendment:publish" in scopes

/** Grants access to draft and review information for editorial staff and amendment:write actors. */
fun Actor.canViewStaffAmendments(): Boolean =
    "admin" in roles || "editor" in roles || "reviewer" in roles || "publisher" in roles || "amendment:write" in scopes

/** Allows actors who can write drafts or publish amendments to link a target version. */
fun Actor.canLinkAmendmentTargets(): Boolean = canWriteAmendmentDrafts() || canPublishAmendments()

/** Allows review-status recalculation by draft writers and callers with a content or amendment write scope. */
fun Actor.canRefreshAmendmentReview(): Boolean =
    canWriteAmendmentDrafts() ||
        "content:write" in scopes ||
        "amendment:write" in scopes

@Component
class WriteAccess(private val identityClient: IdentityClient) {
    /** Authenticates the caller and requires general amendment write access. */
    fun requireAmendmentWriter(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canWriteAmendments()) {
            throw ForbiddenException("amendment write requires editor, publisher, admin, or content:write")
        }
        return actor
    }

    /** Returns the authenticated actor permitted to create or revise amendment drafts. */
    fun requireAmendmentDraftWriter(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canWriteAmendmentDrafts()) {
            throw ForbiddenException("amendment draft write requires editor, publisher, or admin")
        }
        return actor
    }

    /** Returns the authenticated actor permitted to publish, confirm or withdraw amendments. */
    fun requireAmendmentPublisher(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canPublishAmendments()) {
            throw ForbiddenException("amendment publish requires publisher or admin")
        }
        return actor
    }

    /** Authenticates the caller and enforces staff access to revision and review data. */
    fun requireStaffAmendment(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canViewStaffAmendments()) {
            throw ForbiddenException("staff amendment access requires editor, reviewer, publisher, or admin")
        }
        return actor
    }

    /**
     * Returns null for absent credentials or an authenticated actor without staff access. Authentication
     * failures propagate.
     */
    fun staffActorOrNull(authorization: String?): Actor? {
        if (authorization.isNullOrBlank()) {
            return null
        }
        val actor = identityClient.authenticate(authorization)
        return actor.takeIf { it.canViewStaffAmendments() }
    }

    /** Authenticates the actor and enforces the permission to attach a target version to an amendment. */
    fun requireAmendmentLinker(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canLinkAmendmentTargets()) {
            throw ForbiddenException("amendment link-target requires editor, publisher, or admin")
        }
        return actor
    }

    /** Authenticates the actor and requires the right to refresh quote-review status. */
    fun requireAmendmentReviewRefresh(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canRefreshAmendmentReview()) {
            throw ForbiddenException("refresh-review-status requires editor, admin, or an internal write token")
        }
        return actor
    }
}
