package com.constitutionatlas.catalog.client

import com.constitutionatlas.catalog.ConflictException
import com.constitutionatlas.platform.OrderedContentRules
import com.constitutionatlas.platform.OrderedSnapshot
import com.constitutionatlas.platform.documentCitations
import com.constitutionatlas.platform.timedRestClient
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClientException
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@Component
class SuccessorReadinessClient(@Value("\${content.api.url}") contentUrl: String, @Value("\${document.api.url:http://localhost/api/document}") documentUrl: String = "http://localhost/api/document") {
    private val documents = timedRestClient(documentUrl)
    private val client = timedRestClient(contentUrl)

    /** Ordinary publication has no receipt, but its complete content must satisfy the same rules. */
    fun requireValidContent(version: UUID, authorization: String? = null) {
        val snapshot = try {
            val request = client.get().uri("/versions/{version}/content", version)
            authorization?.let { request.header("Authorization", it) }
            request.retrieve().body(OrderedSnapshot::class.java)
        } catch (ex: RestClientException) {
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Content validation is unavailable", ex)
        }
        if (snapshot == null || snapshot.versionId != version) throw ConflictException("Publication content is unavailable", "content_not_ready")
        OrderedContentRules.requireValid(OrderedContentRules.contentErrors(snapshot.roots))
        pinCitations(snapshot, authorization)
    }

    /**
     * Verifies that the attempt receipt identifies this version and settings revision, validates the content,
     * and synchronizes its document citations.
     */
    fun requireReady(version: UUID, attempt: UUID, settings: UUID, authorization: String? = null) {
        val request = client.get().uri("/versions/{version}/publish-receipt?attemptId={attempt}", version, attempt)
        authorization?.let { request.header("Authorization", it) }
        val snapshot = request.retrieve().body(OrderedSnapshot::class.java)
        if (snapshot == null || snapshot.versionId != version || snapshot.settingsRevisionId != settings || snapshot.roots.isEmpty()) throw ConflictException("Successor content or settings are incomplete", "content_not_ready")
        OrderedContentRules.requireValid(OrderedContentRules.contentErrors(snapshot.roots))
        pinCitations(snapshot, authorization)
    }

    /** Asks Document to synchronize citations for the snapshot generation when the content cites documents. */
    private fun pinCitations(snapshot: OrderedSnapshot, authorization: String?) {
        if (snapshot.documentCitations().isEmpty()) return
        val request = documents.post().uri("/versions/${snapshot.versionId}/citations/synchronize")
        authorization?.let { request.header("Authorization", it) }
        request.contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(mapOf("generation" to snapshot.generation)).retrieve().toBodilessEntity()
    }
}
