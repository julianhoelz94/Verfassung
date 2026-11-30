package com.constitutionatlas.catalog.client

import com.constitutionatlas.platform.OrderedSnapshot
import com.constitutionatlas.platform.timedRestClient
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import tools.jackson.databind.JsonNode
import java.util.UUID

interface ArchiveTargetClient {
    /** Loads the exact version's ordered content for archive target validation. */
    fun snapshot(version: UUID, authorization: String?): OrderedSnapshot

    /** Loads the requested document revision so an archive reference can be checked against its source. */
    fun document(document: UUID, revision: Int, authorization: String?): JsonNode
}
class RestArchiveTargetClient(contentUrl: String, documentUrl: String) : ArchiveTargetClient {
    private val content = timedRestClient(contentUrl)
    private val documents = timedRestClient(documentUrl)

    /** Retrieves the ordered snapshot from Content, forwarding caller authorization when supplied. */
    override fun snapshot(version: UUID, authorization: String?): OrderedSnapshot = content.get().uri("/versions/{id}/content", version).headers { if (authorization != null) it.set(HttpHeaders.AUTHORIZATION, authorization) }.retrieve().body(OrderedSnapshot::class.java)!!

    /** Retrieves the numbered revision from Document, forwarding caller authorization when supplied. */
    override fun document(document: UUID, revision: Int, authorization: String?): JsonNode = documents.get().uri("/documents/{id}?revision={revision}", document, revision).headers { if (authorization != null) it.set(HttpHeaders.AUTHORIZATION, authorization) }.retrieve().body(JsonNode::class.java)!!
}

@Configuration
class ArchiveTargetClientConfig {
    /** Supplies the HTTP implementation when no other archive target client is configured. */
    @Bean
    @ConditionalOnMissingBean(ArchiveTargetClient::class)
    fun archiveTargetClient(@Value("\${content.api.url}") contentUrl: String, @Value("\${document.api.url:http://localhost/api/document}") documentUrl: String): ArchiveTargetClient = RestArchiveTargetClient(contentUrl, documentUrl)
}
