package com.constitutionatlas.ingestion.client

import com.constitutionatlas.platform.scalarText
import com.constitutionatlas.platform.timedRestClient
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/** Only the resource operations supported by migration packages are exposed. */
@Component
class MigrationDomainClient(
    @Value("\${document.api.url:http://localhost/api/document}") documentUrl: String,
    @Value("\${amendment.api.url:http://localhost/api/amendment}") amendmentUrl: String,
    @Value("\${catalog.api.url:http://localhost/api/catalog}") catalogUrl: String,
) {
    private val documents = timedRestClient(documentUrl)
    private val amendments = timedRestClient(amendmentUrl)
    private val catalog = timedRestClient(catalogUrl)

    /** Reads document links associated with the import and prepared version using the caller's bearer. */
    fun importLinks(job: java.util.UUID, version: java.util.UUID, authorization: String?) = documents.get().uri("/import-read-back/{id}/links?versionId={version}", job, version).header(HttpHeaders.AUTHORIZATION, authorization.orEmpty()).retrieve().body(JsonNode::class.java)!!

    /** Posts a captured source document to Document-service and requires its persisted result. */
    fun capture(body: Any, authorization: String?) = documents.post().uri("/migration-captures").header(HttpHeaders.AUTHORIZATION, authorization.orEmpty()).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode::class.java)!!

    /** Creates a draft amendment for the selected constitution with the supplied authorization. */
    fun amendment(constitutionId: java.util.UUID, body: Any, authorization: String?) = amendments.post().uri("/constitutions/{id}/amendments", constitutionId).header(HttpHeaders.AUTHORIZATION, authorization.orEmpty()).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode::class.java)!!

    /**
     * Attaches an exact document revision, re-reading the relationship to recover an already committed or
     * lost-response write.
     */
    fun documentLink(type: String, target: java.util.UUID, body: Map<String, String?>, authorization: String?): JsonNode {
        /** Reads the target's document relationships within the requested revision scope. */
        fun links() = documents.get().uri { builder ->
            builder.path("/links/{type}/{id}").apply { body["scopeRevisionId"]?.let { queryParam("scopeRevisionId", it) } }.build(type, target)
        }.header(HttpHeaders.AUTHORIZATION, authorization.orEmpty()).retrieve().body(JsonNode::class.java)!!
        return reconcileDocumentLink(body.getValue("documentId")!!, body.getValue("revisionId")!!, ::links) {
            documents.post().uri("/links/{type}/{id}", type, target).header(HttpHeaders.AUTHORIZATION, authorization.orEmpty()).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode::class.java)!!
        }
    }

    /** Posts a migration's legacy identity mapping to Catalog with the caller's authorization. */
    fun legacyMapping(body: Any, authorization: String?) = catalog.post().uri("/legacy-mappings").header(HttpHeaders.AUTHORIZATION, authorization.orEmpty()).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode::class.java)!!

    /** Creates a curated Catalog comparison from the prepared migration payload. */
    fun comparison(body: Any, authorization: String?) = catalog.post().uri("/curated-comparisons").header(HttpHeaders.AUTHORIZATION, authorization.orEmpty()).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode::class.java)!!
}

/** A lost response must not turn a committed exact relationship into a permanently failed item. */
internal fun reconcileDocumentLink(document: String, revision: String, read: () -> JsonNode, attach: () -> JsonNode): JsonNode {
    /** Checks whether the returned relationships already include the exact document and revision pair. */
    fun matches(links: JsonNode): Boolean = links.any { it.path("documentId").scalarText() == document && it.path("revisionId").scalarText() == revision }
    val existing = read()
    if (matches(existing)) return existing
    return try {
        attach()
    } catch (failure: RuntimeException) {
        val recovered = runCatching(read).getOrNull()
        if (recovered != null && matches(recovered)) recovered else throw failure
    }
}
