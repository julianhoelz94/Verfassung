package com.constitutionatlas.catalog.client

import com.constitutionatlas.platform.Actor
import com.constitutionatlas.platform.ForbiddenException
import com.constitutionatlas.platform.IdentityClient
import org.springframework.stereotype.Component

/** Allows catalog edits for the editor or admin role or the catalog write scope. */
fun Actor.canWriteCatalog(): Boolean =
    "admin" in roles || "editor" in roles || "catalog:write" in scopes

/** Allows catalog publication for the publisher or admin role or the catalog publish scope. */
fun Actor.canPublishCatalog(): Boolean =
    "admin" in roles || "publisher" in roles || "catalog:publish" in scopes

/** Recognizes editorial staff roles and the catalog write scope for staff listings. */
fun Actor.canViewStaffCatalog(): Boolean =
    "admin" in roles || "editor" in roles || "reviewer" in roles || "publisher" in roles || "catalog:write" in scopes

@Component
class WriteAccess(private val identityClient: IdentityClient) {
    /** Authenticates the caller and requires the ingestion publication scope for access to reservations. */
    fun requireImportPublisher(authorization: String?): Actor = identityClient.authenticate(authorization).also {
        if ("ingestion:publish" !in it.scopes) throw ForbiddenException("Import reservation access requires ingestion:publish")
    }

    /** Allows staff to discover unpublished comparisons and falls back to public visibility if authentication fails. */
    fun mayViewArchiveComparisons(authorization: String?): Boolean =
        !authorization.isNullOrBlank() && runCatching { identityClient.authenticate(authorization).canViewStaffCatalog() }.getOrDefault(false)

    /** Requires an authenticated reviewer or administrator to review an archive comparison. */
    fun requireArchiveReviewer(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (actor.roles.none { it == "reviewer" || it == "admin" }) throw ForbiddenException("Comparison review requires reviewer or admin")
        return actor
    }

    /** Requires a publisher or administrator with fresh authenticator confirmation to publish a comparison. */
    fun requireArchivePublisher(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (actor.roles.none { it == "publisher" || it == "admin" } || !actor.stepUpFresh) throw ForbiddenException("Comparison publication requires publisher and fresh authenticator confirmation")
        return actor
    }

    /** Allows authenticated staff and designated import or content workers to read private catalog records. */
    fun mayViewPrivateCatalog(authorization: String?): Boolean {
        if (authorization.isNullOrBlank()) return false
        return try {
            val actor = identityClient.authenticate(authorization)
            actor.canViewStaffCatalog() || actor.scopes.any { it == "ingestion:import" || it == "ingestion:publish" || it == "content:write" }
        } catch (_: RuntimeException) {
            false
        }
    }

    /** Returns the authenticated actor if their role or scope permits catalog writes. */
    fun requireCatalogWriter(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canWriteCatalog()) {
            throw ForbiddenException("catalog write requires editor, admin, or catalog:write")
        }
        return actor
    }

    /** Returns the authenticated actor if their role or scope permits catalog publication. */
    fun requireCatalogPublisher(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canPublishCatalog()) {
            throw ForbiddenException("catalog publish requires publisher, admin, or catalog:publish")
        }
        return actor
    }

    /** Accepts catalog publishers and callers with the ingestion publication scope for version publication. */
    fun requireVersionPublisher(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canPublishCatalog() && "ingestion:publish" !in actor.scopes) {
            throw ForbiddenException("version publication requires publisher or ingestion:publish")
        }
        return actor
    }

    /** Authenticates the caller and requires access to the staff catalog listing. */
    fun requireStaffCatalog(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canViewStaffCatalog()) {
            throw ForbiddenException("staff catalog listing requires editor, reviewer, publisher, or admin")
        }
        return actor
    }
}
