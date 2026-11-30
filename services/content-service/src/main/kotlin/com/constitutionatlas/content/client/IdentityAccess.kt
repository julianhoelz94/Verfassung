package com.constitutionatlas.content.client

import com.constitutionatlas.platform.Actor
import com.constitutionatlas.platform.ForbiddenException
import com.constitutionatlas.platform.IdentityClient
import org.springframework.stereotype.Component

/** Accepts administrator and editor roles or the content:write scope. */
fun Actor.canWriteContent(): Boolean =
    "admin" in roles || "editor" in roles || "content:write" in scopes

@Component
class WriteAccess(private val identityClient: IdentityClient) {
    /** Authenticates the caller and requires the ingestion:publish scope for import sealing. */
    fun requireImportPublisher(authorization: String?): Actor = identityClient.authenticate(authorization).also {
        if ("ingestion:publish" !in it.scopes) throw ForbiddenException("Import sealing requires ingestion:publish")
    }

    /** Authenticates the caller and requires a role or scope that permits content writes. */
    fun requireContentWriter(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canWriteContent()) {
            throw ForbiddenException("content write requires editor, admin, or content:write")
        }
        return actor
    }
}
