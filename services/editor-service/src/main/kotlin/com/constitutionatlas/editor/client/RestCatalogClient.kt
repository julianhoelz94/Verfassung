package com.constitutionatlas.editor.client

import com.constitutionatlas.editor.ConflictException
import com.constitutionatlas.editor.DownstreamException
import com.constitutionatlas.platform.NotFoundException
import com.constitutionatlas.platform.timedRestClient
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.util.UUID

@JsonIgnoreProperties(ignoreUnknown = true)
data class CatalogVersion(
    val id: UUID,
    val constitutionId: UUID,
    val versionLabel: String,
    val publicationStatus: String,
    val effectiveDate: LocalDate? = null,
    val languageCode: String = "en",
    val predecessorVersionId: UUID? = null,
    val hopKind: String = "initial",
    val listing: String = "public",
    val legalVersionId: UUID? = null,
    val currentVersionId: UUID? = null,
    val legalPredecessorVersionId: UUID? = null,
    val editorialPredecessorVersionId: UUID? = null,
    val sourceEvidence: com.constitutionatlas.platform.SourceEvidence? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
private data class CatalogVersionListItem(
    val id: UUID,
    val versionLabel: String,
    val effectiveDate: LocalDate? = null,
    val languageCode: String = "en",
    val predecessorVersionId: UUID? = null,
    val hopKind: String = "initial",
    val listing: String = "public",
    val legalVersionId: UUID? = null,
    val currentVersionId: UUID? = null,
    val legalPredecessorVersionId: UUID? = null,
    val editorialPredecessorVersionId: UUID? = null,
) {
    /** Projects a listed version into the published Catalog view for its parent constitution. */
    fun toVersion(constitutionId: UUID) = CatalogVersion(
        id = id,
        constitutionId = constitutionId,
        versionLabel = versionLabel,
        publicationStatus = "published",
        effectiveDate = effectiveDate,
        languageCode = languageCode,
        predecessorVersionId = predecessorVersionId,
        hopKind = hopKind,
        listing = listing,
        legalVersionId = legalVersionId,
        currentVersionId = currentVersionId,
        legalPredecessorVersionId = legalPredecessorVersionId,
        editorialPredecessorVersionId = editorialPredecessorVersionId,
    )
}

interface CatalogClient {
    /** Reads the source version metadata used in editing and publication. */
    fun getVersion(versionId: UUID): CatalogVersion

    /** Requests a draft successor with the given predecessor and hop kind. */
    fun createDraftVersion(
        constitutionId: UUID,
        versionLabel: String,
        effectiveDate: LocalDate?,
        languageCode: String,
        predecessorVersionId: UUID,
        hopKind: String,
        publicationComment: String? = null,
    ): CatalogVersion

    /** Lists versions of a constitution for the requested Catalog listing. */
    fun listVersions(constitutionId: UUID, listing: String = "all"): List<CatalogVersion>

    /** Publishes a Catalog version and returns its resulting state. */
    fun publishVersion(versionId: UUID): CatalogVersion
}

class RestCatalogClient(
    catalogUrl: String,
    private val bearerToken: String? = null,
) : CatalogClient {
    private val client: RestClient = timedRestClient(catalogUrl)

    /** Fetches a version by ID and translates Catalog lookup failures into editor errors. */
    override fun getVersion(versionId: UUID): CatalogVersion {
        val body = try {
            client.get()
                .uri("/versions/{id}", versionId)
                .retrieve()
                .body(CatalogVersion::class.java)
        } catch (ex: RestClientResponseException) {
            if (ex.statusCode == HttpStatus.NOT_FOUND) {
                throw NotFoundException("Unknown version '$versionId'")
            }
            throw DownstreamException("catalog version lookup failed", ex)
        } catch (ex: RestClientException) {
            throw DownstreamException("catalog version lookup failed", ex)
        } ?: throw NotFoundException("Unknown version '$versionId'")
        return body
    }

    /** Sends successor metadata to Catalog and preserves its conflict code when available. */
    override fun createDraftVersion(
        constitutionId: UUID,
        versionLabel: String,
        effectiveDate: LocalDate?,
        languageCode: String,
        predecessorVersionId: UUID,
        hopKind: String,
        publicationComment: String?,
    ): CatalogVersion {
        try {
            val request = client.post()
                .uri("/constitutions/{id}/versions", constitutionId)
                .contentType(MediaType.APPLICATION_JSON)
            authorize(request)
            return request
                .body(
                    mapOf(
                        "versionLabel" to versionLabel,
                        "effectiveDate" to effectiveDate,
                        "languageCode" to languageCode,
                        "predecessorVersionId" to predecessorVersionId,
                        "hopKind" to hopKind,
                        "publicationComment" to publicationComment,
                    ),
                )
                .retrieve()
                .body(CatalogVersion::class.java)
                ?: throw DownstreamException("catalog create version returned no body")
        } catch (ex: RestClientResponseException) {
            if (ex.statusCode == HttpStatus.CONFLICT) {
                val code = parseConflictCode(ex.responseBodyAsString)
                if (code == "not_editorial_tip" || code == "not_legal_tip") {
                    throw ConflictException("Predecessor is no longer the required tip", code)
                }
                throw ConflictException("Version '$versionLabel' already exists")
            }
            throw DownstreamException("catalog create version failed", ex)
        } catch (ex: RestClientException) {
            throw DownstreamException("catalog create version failed", ex)
        }
    }

    /** Reads the requested version listing from the configured Catalog service. */
    override fun listVersions(constitutionId: UUID, listing: String): List<CatalogVersion> =
        try {
            val request = client.get()
                .uri("/constitutions/{id}/versions?listing={listing}", constitutionId, listing)
            authorize(request)
            request
                .retrieve()
                .body(VERSION_LIST)
                ?.map { it.toVersion(constitutionId) }
                ?: emptyList()
        } catch (ex: RestClientException) {
            throw DownstreamException("catalog list versions failed", ex)
        }

    /** Posts the publish command and requires the updated version in the response. */
    override fun publishVersion(versionId: UUID): CatalogVersion {
        try {
            val request = client.post().uri("/versions/{id}/publish", versionId)
            authorize(request)
            return request
                .retrieve()
                .body(CatalogVersion::class.java)
                ?: throw DownstreamException("catalog publish returned no body")
        } catch (ex: RestClientException) {
            throw DownstreamException("catalog publish failed", ex)
        }
    }

    /** Applies the configured downstream bearer credential when present. */
    private fun authorize(spec: RestClient.RequestHeadersSpec<*>) {
        if (!bearerToken.isNullOrBlank()) {
            spec.header("Authorization", bearerHeader(bearerToken))
        }
    }

    companion object {
        private val VERSION_LIST = object : ParameterizedTypeReference<List<CatalogVersionListItem>>() {}
        private val objectMapper = JsonMapper()

        /** Extracts a textual domain code from a Catalog error, returning null for malformed responses. */
        private fun parseConflictCode(body: String): String? =
            try {
                objectMapper.readTree(body)?.get("code")?.takeIf { it.isTextual }?.textValue()
            } catch (_: Exception) {
                null
            }
    }
}

@Configuration
class CatalogClientConfig {
    /** Configures Catalog access with the endpoint and optional downstream bearer token. */
    @Bean
    @ConditionalOnMissingBean(CatalogClient::class)
    fun catalogClient(
        @Value("\${catalog.api.url}") catalogUrl: String,
        @Value("\${editor.downstream.bearer:}") bearer: String,
    ): CatalogClient = RestCatalogClient(catalogUrl, bearer.trim().ifBlank { null })
}
