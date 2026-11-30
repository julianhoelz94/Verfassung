package com.constitutionatlas.search.auth

import com.constitutionatlas.platform.Actor
import com.constitutionatlas.platform.ForbiddenException
import com.constitutionatlas.platform.IdentityClient
import org.springframework.stereotype.Component

/** Reports whether the actor has publisher/admin access or the search:reindex scope. */
fun Actor.canReindex(): Boolean =
    "admin" in roles || "publisher" in roles || "search:reindex" in scopes

@Component
class WriteAccess(private val identityClient: IdentityClient) {
    /** Authenticates the bearer and rejects actors lacking publisher/admin access or search:reindex. */
    fun requireReindex(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canReindex()) {
            throw ForbiddenException("reindex requires publisher, admin, or search:reindex")
        }
        return actor
    }
}
