package com.constitutionatlas.identity.client

import com.constitutionatlas.identity.repo.AuditOutboxRepository
import com.constitutionatlas.identity.repo.PendingAudit
import com.constitutionatlas.platform.timedRestClient
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.node.ObjectNode
import java.util.UUID

open class DurableAuditClient(private val outbox: AuditOutboxRepository) : AuditClient {
    /** Enqueues the audit event in the identity database within the current transaction. */
    @Transactional
    override fun record(action: String, entityType: String, entityId: UUID, actorId: UUID?, actorEmail: String?, payload: Map<String, Any?>) {
        outbox.enqueue(mapOf("action" to action, "entityType" to entityType, "entityId" to entityId, "actorId" to actorId, "actorEmail" to actorEmail, "payload" to payload))
    }
}

fun interface AuditDeliveryClient {
    /** Delivers one outbox event and signals failure to its publisher by throwing. */
    fun deliver(event: PendingAudit)
}

class RestAuditDeliveryClient(auditUrl: String, private val bearerToken: String?) : AuditDeliveryClient {
    private val client = timedRestClient(auditUrl)

    /**
     * Posts the original event ID and timestamp to Audit, supplying the configured bearer token when
     * present.
     */
    override fun deliver(event: PendingAudit) {
        val body = (event.body as ObjectNode).deepCopy().put("eventId", event.eventId.toString()).put("occurredAt", event.occurredAt.toString())
        val request = client.post().uri("/events").contentType(MediaType.APPLICATION_JSON)
        if (!bearerToken.isNullOrBlank()) request.header("Authorization", if (bearerToken.startsWith("Bearer ")) bearerToken else "Bearer $bearerToken")
        request.body(body).retrieve().toBodilessEntity()
    }
}

@Configuration
class AuditClientConfig {
    /** Supplies the outbox-backed recorder used by identity operations. */
    @Bean
    fun auditClient(outbox: AuditOutboxRepository): AuditClient = DurableAuditClient(outbox)

    /** Configures HTTP delivery to Audit with an optional bearer credential. */
    @Bean
    fun auditDeliveryClient(@Value("\${audit.api.url}") url: String, @Value("\${audit.api.bearer:}") bearer: String): AuditDeliveryClient =
        RestAuditDeliveryClient(url, bearer.trim().ifBlank { null })
}

@Component
class AuditOutboxPublisher(
    private val outbox: AuditOutboxRepository,
    private val delivery: AuditDeliveryClient,
    transactions: PlatformTransactionManager,
) {
    private val transaction = TransactionTemplate(transactions)
    private val log = LoggerFactory.getLogger(javaClass)

    /** Attempts up to ten due events, recording each success or failure in the event's claim transaction. */
    @Scheduled(fixedDelayString = "\${identity.audit.poll-ms:5000}", initialDelayString = "\${identity.audit.poll-ms:5000}")
    fun processDue() {
        repeat(10) {
            val found = transaction.execute {
                val event = outbox.claimNext() ?: return@execute false
                try {
                    delivery.deliver(event)
                    outbox.delivered(event.eventId)
                } catch (ex: RuntimeException) {
                    // Keep payloads and credentials out of delivery diagnostics.
                    log.warn("security audit delivery {} failed: {}", event.eventId, ex.javaClass.simpleName)
                    outbox.failed(event.eventId, ex.javaClass.simpleName)
                }
                true
            }
            if (found != true) return
        }
    }
}
