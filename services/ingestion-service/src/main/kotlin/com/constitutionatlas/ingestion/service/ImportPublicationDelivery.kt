package com.constitutionatlas.ingestion.service

import com.constitutionatlas.ingestion.repo.ImportPublicationOutbox
import com.constitutionatlas.platform.timedRestClientBuilder
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Duration

@Service
class ImportPublicationDelivery(
    private val outbox: ImportPublicationOutbox,
    private val mapper: ObjectMapper,
    @Value("\${audit.api.url}") auditUrl: String,
    @Value("\${search.api.url}") searchUrl: String,
    @Value("\${ingestion.audit.token:}") private val auditToken: String,
    @Value("\${ingestion.search.token:}") private val searchToken: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // Reindexing may exceed the normal five-second service read timeout.
    private val audit = timedRestClientBuilder(auditUrl, Duration.ofSeconds(60)).build()
    private val search = timedRestClientBuilder(searchUrl, Duration.ofSeconds(60)).build()

    /**
     * Delivers locked audit/search events, retaining unconfigured events and scheduling retries for downstream
     * failures before continuing the batch.
     */
    @Scheduled(initialDelay = 30_000, fixedDelay = 30_000)
    @Transactional
    fun deliverPending() {
        for (event in outbox.pending()) {
            try {
                when (event.type) {
                    "audit_publish" -> {
                        if (auditToken.isBlank()) continue
                        val payload = mapper.readTree(event.payload) as tools.jackson.databind.node.ObjectNode
                        payload.put("eventId", event.id.toString())
                        payload.put("occurredAt", event.createdAt.toString())
                        audit.post().uri("/events").header("Authorization", bearer(auditToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(payload)
                            .retrieve().toBodilessEntity()
                    }
                    "search_reindex" -> {
                        if (searchToken.isBlank()) continue
                        search.post().uri("/reindex").header("Authorization", bearer(searchToken))
                            .retrieve().toBodilessEntity()
                    }
                    else -> error("Unknown publication event type")
                }
                outbox.delivered(event.id)
            } catch (ex: RuntimeException) {
                outbox.retry(event.id, event.attempts)
                log.warn("Import publication delivery {} failed on attempt {}: {}", event.id, event.attempts + 1, ex.javaClass.simpleName)
            }
        }
    }

    /** Adds the Bearer prefix only when the configured credential does not already contain it. */
    private fun bearer(value: String): String = if (value.startsWith("Bearer ")) value else "Bearer $value"
}
