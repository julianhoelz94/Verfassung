package com.constitutionatlas.ingestion.client

import com.constitutionatlas.platform.Actor
import com.constitutionatlas.platform.ForbiddenException
import com.constitutionatlas.platform.IdentityClient
import org.springframework.stereotype.Component

/** Reports whether the actor has editor/admin access or the ingestion:import scope. */
fun Actor.canImport(): Boolean = "editor" in roles || "admin" in roles || "ingestion:import" in scopes

@Component
class WriteAccess(private val identityClient: IdentityClient) {
    /** Authenticates the bearer and rejects actors lacking editor/admin access or ingestion:import. */
    fun requireImporter(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canImport()) {
            throw ForbiddenException("import requires editor, admin, or ingestion:import")
        }
        return actor
    }

    /** Requires an authenticated editor or administrator for draft preparation and setup changes. */
    fun requireEditor(authorization: String?): Actor = requireRole(authorization, "editor")

    /** Requires an authenticated reviewer or administrator for import review decisions. */
    fun requireReviewer(authorization: String?): Actor = requireRole(authorization, "reviewer")

    /** Requires publisher/admin access and fresh authenticator confirmation before publication. */
    fun requirePublisher(authorization: String?): Actor {
        val actor = requireRole(authorization, "publisher")
        if (!actor.stepUpFresh) throw ForbiddenException("Fresh authenticator confirmation required")
        return actor
    }

    /** Resolves the bearer and requires the editor, reviewer, publisher or admin role. */
    fun requireStaff(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (actor.roles.none { it in setOf("editor", "reviewer", "publisher", "admin") }) {
            throw ForbiddenException("staff role required")
        }
        return actor
    }

    /** Resolves the bearer through Identity and returns the authenticated actor. */
    fun authenticate(authorization: String?): Actor = identityClient.authenticate(authorization)

    /** Authenticates the bearer and permits the requested role or administrator access. */
    private fun requireRole(authorization: String?, role: String): Actor {
        val actor = identityClient.authenticate(authorization)
        if (role !in actor.roles && "admin" !in actor.roles) throw ForbiddenException("$role role required")
        return actor
    }
}

/** Request-thread credentials for synchronous downstream calls; nested scopes restore their parent. */
object DownstreamAuth {
    private val holder = ThreadLocal<String?>()

    /**
     * Runs synchronous downstream work with the supplied bearer, restoring the previous thread-local
     * credential even on failure.
     */
    fun <T> withAuthorization(authorization: String?, block: () -> T): T {
        val previous = holder.get()
        holder.set(authorization)
        return try {
            block()
        } finally {
            if (previous == null) holder.remove() else holder.set(previous)
        }
    }

    /** Returns the current thread's downstream authorization header, or null outside an authorized scope. */
    fun header(): String? = holder.get()
}
