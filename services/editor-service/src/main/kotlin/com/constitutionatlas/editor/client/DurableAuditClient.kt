package com.constitutionatlas.editor.client

import com.constitutionatlas.editor.repo.EditorRepository
import com.constitutionatlas.editor.repo.PendingAudit
import com.constitutionatlas.editor.service.DomainEvents
import com.constitutionatlas.platform.Actor
import com.constitutionatlas.platform.timedRestClient
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.node.ObjectNode
import java.util.UUID

open class DurableAuditClient(private val repository: EditorRepository) : AuditClient {
    /** Enqueues an audit append event in the editor database for an edit session. */
    @Transactional
    override fun record(actor: Actor, action: String, entityType: String, entityId: UUID, payload: Map<String, Any?>) {
        require(entityType == "edit_session") { "Editor audit events must belong to an edit session" }
        repository.insertOutboxEvent(
            entityId,
            DomainEvents.AUDIT_APPEND_REQUESTED,
            mapOf(
                "actorId" to actor.id,
                "actorEmail" to actor.email,
                "action" to action,
                "entityType" to entityType,
                "entityId" to entityId,
                "payload" to payload,
            ),
        )
    }
}

fun interface AuditDeliveryClient {
    /** Sends a pending editor event to the audit service. */
    fun deliver(event: PendingAudit)
}

class RestAuditDeliveryClient(auditUrl: String, private val bearerToken: String?) : AuditDeliveryClient {
    private val client = timedRestClient(auditUrl)

    /** Posts the event ID and original timestamp with its payload so audit delivery can be retried. */
    override fun deliver(event: PendingAudit) {
        val body = (event.body as ObjectNode).deepCopy().put("eventId", event.eventId.toString()).put("occurredAt", event.occurredAt.toString())
        val request = client.post().uri("/events").contentType(MediaType.APPLICATION_JSON)
        if (!bearerToken.isNullOrBlank()) request.header("Authorization", bearerHeader(bearerToken))
        request.body(body).retrieve().toBodilessEntity()
    }
}

@Configuration
class AuditClientConfig {
    /** Uses the editor repository to persist audit events with session changes. */
    @Bean
    fun auditClient(repository: EditorRepository): AuditClient = DurableAuditClient(repository)

    /** Configures the audit endpoint and optional bearer credential for outbox delivery. */
    @Bean
    fun auditDeliveryClient(@Value("\${audit.api.url}") url: String, @Value("\${editor.downstream.bearer:}") bearer: String): AuditDeliveryClient =
        RestAuditDeliveryClient(url, bearer.trim().ifBlank { null })
}
