package com.constitutionatlas.audit.client

import com.constitutionatlas.platform.Actor
import com.constitutionatlas.platform.ForbiddenException
import com.constitutionatlas.platform.IdentityClient
import org.springframework.stereotype.Component

/** Allows editors, administrators, and credentials with the audit:append scope to append events. */
fun Actor.canAppendAudit(): Boolean =
    "admin" in roles || "editor" in roles || "audit:append" in scopes

/** Allows administrators and credentials with the audit:read scope to read events. */
fun Actor.canReadAudit(): Boolean =
    "admin" in roles || "audit:read" in scopes

@Component
class WriteAccess(private val identityClient: IdentityClient) {
    /** Authenticates the caller and returns the actor authorized to append an audit event. */
    fun requireAuditAppender(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canAppendAudit()) {
            throw ForbiddenException("audit append requires editor, admin, or audit:append")
        }
        return actor
    }

    /** Authenticates the caller and rejects access to event history without audit read permission. */
    fun requireAuditReader(authorization: String?): Actor {
        val actor = identityClient.authenticate(authorization)
        if (!actor.canReadAudit()) {
            throw ForbiddenException("audit read requires admin or audit:read")
        }
        return actor
    }
}
