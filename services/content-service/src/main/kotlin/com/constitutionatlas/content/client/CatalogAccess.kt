package com.constitutionatlas.content.client

import com.constitutionatlas.content.CatalogUnavailableException
import com.constitutionatlas.content.VersionPublishedException
import com.constitutionatlas.platform.IdentityClient
import com.constitutionatlas.platform.NotFoundException
import com.constitutionatlas.platform.timedRestClient
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import org.springframework.web.filter.OncePerRequestFilter
import java.util.UUID

@JsonIgnoreProperties(ignoreUnknown = true)
data class CatalogVersion(
    val id: UUID,
    val publicationStatus: String,
    val constitutionId: UUID? = null,
    val listing: String = "public",
    val currentVersionId: UUID? = null,
    val countryCode: String? = null,
    val jurisdictionId: UUID? = null,
)

data class StructuralLevel(
    val kindCode: String,
    val mayHoldText: Boolean,
    val mayHoldChildren: Boolean,
    val allowedChildKinds: List<String>,
    val titlePolicy: String = "optional",
    val labelPolicy: String = "optional",
    val root: Boolean = false,
)

data class StructuralOutline(val kinds: List<StructuralLevel>)

data class StructuralSettings(val id: UUID, val outline: StructuralOutline)

interface CatalogClient {
    /**
     * Verifies that the version belongs to this import publication attempt. Clients without reservation
     * support reject the operation.
     */
    fun requireImportReservation(versionId: UUID, attemptId: UUID): Unit = throw UnsupportedOperationException("Import reservation lookup is unavailable")

    /** Reads Catalog metadata for a version, returning null for an unknown version. */
    fun getVersion(versionId: UUID): CatalogVersion?

    /** Reads the version's structural settings when the client supports them. */
    fun getSettings(versionId: UUID): StructuralSettings? = null
}

private object ContentDownstreamAuth {
    private val holder = ThreadLocal<String?>()

    /** Returns the incoming authorization header associated with the current request thread. */
    fun header(): String? = holder.get()

    /** Makes the incoming credential available during the supplied block and clears it in a finally clause. */
    fun withAuthorization(authorization: String?, block: () -> Unit) {
        holder.set(authorization)
        try {
            block()
        } finally {
            holder.remove()
        }
    }
}

@Component
class ContentCatalogAuthFilter : OncePerRequestFilter() {
    /** Scopes downstream authorization to the servlet request while the filter chain executes. */
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, filterChain: FilterChain) {
        ContentDownstreamAuth.withAuthorization(request.getHeader(HttpHeaders.AUTHORIZATION)) {
            filterChain.doFilter(request, response)
        }
    }
}

class RestCatalogClient(
    catalogUrl: String,
) : CatalogClient {
    private val client: RestClient = timedRestClient(catalogUrl).mutate().requestInterceptor { request, body, execution ->
        ContentDownstreamAuth.header()?.let { request.headers.set(HttpHeaders.AUTHORIZATION, it) }
        execution.execute(request, body)
    }.build()

    /** Asks Catalog to verify the version and attempt ID against its import reservation. */
    override fun requireImportReservation(versionId: UUID, attemptId: UUID) {
        client.get().uri("/versions/{id}/import-reservation?attemptId={attempt}", versionId, attemptId).retrieve().toBodilessEntity()
    }

    /** Loads a version's structural settings, translating HTTP client failures to Catalog unavailability. */
    override fun getSettings(versionId: UUID): StructuralSettings? =
        try {
            client.get().uri("/versions/{id}/settings", versionId).retrieve().body(StructuralSettings::class.java)
        } catch (ex: RestClientException) {
            throw CatalogUnavailableException("catalog settings lookup failed", ex)
        }

    /** Reads version metadata over HTTP, distinguishing unknown versions from Catalog failures. */
    override fun getVersion(versionId: UUID): CatalogVersion? =
        try {
            client.get()
                .uri("/versions/{id}", versionId)
                .retrieve()
                .body(CatalogVersion::class.java)
        } catch (ex: RestClientResponseException) {
            if (ex.statusCode == HttpStatus.NOT_FOUND) {
                null
            } else {
                throw CatalogUnavailableException("catalog version lookup failed", ex)
            }
        } catch (ex: RestClientException) {
            throw CatalogUnavailableException("catalog version lookup failed", ex)
        }
}

@Component
class PublicationGuard(private val catalogClient: CatalogClient) {
    /** Rejects updates to a version that Catalog identifies as published. */
    fun requireWritable(versionId: UUID) {
        val version = catalogClient.getVersion(versionId) ?: return
        if (version.publicationStatus.equals("published", ignoreCase = true)) {
            throw VersionPublishedException()
        }
    }
}

@Component
class ContentReadAccess(private val catalogClient: CatalogClient, private val identityClient: IdentityClient) {
    /**
     * Allows published snapshots to be read publicly and checks editorial roles or service scopes for
     * unpublished versions. Inaccessible versions appear unknown.
     */
    fun requireVisible(versionId: UUID, authorization: String?) {
        val version = catalogClient.getVersion(versionId) ?: throw NotFoundException("Unknown version")
        // Public listings show current legal editions, but published snapshot permalinks
        // remain readable after a later editorial correction (ADR 0005).
        if (version.publicationStatus == "published") {
            return
        }
        val actor = runCatching { identityClient.authenticate(authorization) }.getOrNull()
        if (actor == null ||
            actor.roles.none { it in setOf("editor", "reviewer", "publisher", "admin") } &&
            actor.scopes.none { it in setOf("catalog:write", "content:write", "ingestion:publish") }
        ) {
            throw NotFoundException("Unknown version")
        }
    }
}

@Configuration
class CatalogClientConfig {
    /** Configures the HTTP client used for Catalog version and reservation checks. */
    @Bean
    @ConditionalOnMissingBean(CatalogClient::class)
    fun catalogClient(@Value("\${catalog.api.url}") catalogUrl: String): CatalogClient =
        RestCatalogClient(catalogUrl)
}
