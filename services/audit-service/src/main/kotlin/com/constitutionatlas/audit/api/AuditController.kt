package com.constitutionatlas.audit.api

import com.constitutionatlas.audit.client.WriteAccess
import com.constitutionatlas.audit.repo.AuditRepository
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
class AuditController(
    private val auditRepository: AuditRepository,
    private val writeAccess: WriteAccess,
) {
    /**
     * Appends an event and returns the stored record.
     *
     * A service credential with the audit:append scope and no roles may supply the actor and event time.
     * For other authorized callers the server supplies both from the authenticated actor and its own
     * clock.
     */
    @PostMapping("/events")
    @ResponseStatus(HttpStatus.CREATED)
    fun append(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: AppendEventRequest,
    ): AuditEventDto {
        val actor = writeAccess.requireAuditAppender(authorization)
        val attributed =
            if (actor.roles.isEmpty() && "audit:append" in actor.scopes) {
                request
            } else {
                request.copy(actorId = actor.id, actorEmail = actor.email, occurredAt = null)
            }
        val id = auditRepository.insert(attributed)
        return requireNotNull(auditRepository.findById(id))
    }

    /** Returns an entity's events, newest first, after checking the caller's audit read permission. */
    @GetMapping("/events")
    fun list(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestParam entityType: String,
        @RequestParam entityId: UUID,
    ): List<AuditEventDto> {
        writeAccess.requireAuditReader(authorization)
        return auditRepository.listByEntity(entityType, entityId)
    }

    /** Checks append permission before rejecting attempts to replace, edit, or delete an audit event. */
    @PutMapping("/events", "/events/{id}")
    @PatchMapping("/events", "/events/{id}")
    @DeleteMapping("/events", "/events/{id}")
    fun mutationsRejected(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable(required = false) id: UUID?,
    ) {
        writeAccess.requireAuditAppender(authorization)
        throw UnsupportedOperationException("audit_events is append-only")
    }
}
