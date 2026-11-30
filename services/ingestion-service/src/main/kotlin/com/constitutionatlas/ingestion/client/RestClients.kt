package com.constitutionatlas.ingestion.client

import com.constitutionatlas.ingestion.api.ImportArticle
import com.constitutionatlas.ingestion.api.ImportOutline
import com.constitutionatlas.ingestion.api.ImportOutlineKind
import com.constitutionatlas.platform.OrderedNodeWrite
import com.constitutionatlas.platform.OrderedSnapshot
import com.constitutionatlas.platform.OrderedSnapshotWrite
import com.constitutionatlas.platform.timedRestClientBuilder
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import java.time.LocalDate
import java.util.UUID

/** Builds a timed HTTP client that forwards the current request-thread authorization header. */
private fun restClient(baseUrl: String): RestClient =
    timedRestClientBuilder(baseUrl)
        .requestInterceptor { request, body, execution ->
            DownstreamAuth.header()?.let { request.headers.set(HttpHeaders.AUTHORIZATION, it) }
            execution.execute(request, body)
        }
        .build()

/** Posts JSON to the expanded URI and requires a non-null response body of the requested type. */
private fun <T : Any> RestClient.postJson(path: String, body: Any, type: Class<T>, vararg uriVars: Any): T =
    post()
        .uri(path, *uriVars)
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .retrieve()
        .body(type)!!

/** Sends a JSON replacement request and propagates downstream HTTP failures. */
private fun RestClient.putJson(path: String, body: Any, vararg uriVars: Any) {
    put()
        .uri(path, *uriVars)
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .retrieve()
        .toBodilessEntity()
}

class RestCatalogClient(
    catalogUrl: String,
) : CatalogClient {
    private val client: RestClient = restClient(catalogUrl)

    /**
     * Posts recoverable constitution creation and translates Catalog's explicit no-write rejection into
     * SetupCreationRejectedException.
     */
    override fun createSetupConstitution(operationId: UUID, request: com.constitutionatlas.ingestion.api.SetupProposalRequest): DownstreamSetupConstitution {
        val body = mapOf(
            "creationAttemptId" to operationId,
            "slug" to request.constitutionSlug.trim(),
            "title" to request.constitutionTitle.trim(),
            "predecessorConstitutionId" to request.predecessorConstitutionId,
            "interim" to request.interim,
            "outline" to request.outline.kinds,
        )
        return try {
            if (request.jurisdictionId != null) {
                client.postJson("/jurisdictions/{id}/constitutions", body, DownstreamSetupConstitution::class.java, request.jurisdictionId)
            } else {
                client.postJson("/countries/{iso}/constitutions", body, DownstreamSetupConstitution::class.java, request.isoCode.trim().uppercase())
            }
        } catch (ex: RestClientResponseException) {
            val code = runCatching { ex.getResponseBodyAs(Map::class.java)?.get("code") }.getOrNull()
            if (ex.statusCode == HttpStatus.CONFLICT && code == "constitution_creation_rejected") throw SetupCreationRejectedException()
            throw ex
        }
    }

    /** Reads a jurisdiction's owning record from Catalog's jurisdiction-detail response. */
    override fun getJurisdiction(id: UUID): DownstreamJurisdiction =
        client.get().uri("/jurisdictions/{id}", id).retrieve().body(JurisdictionWire::class.java)!!.jurisdiction

    /** Reads a jurisdiction's constitution list and returns the first matching slug. */
    override fun findJurisdictionConstitution(id: UUID, slug: String): DownstreamConstitution? =
        client.get().uri("/jurisdictions/{id}", id).retrieve().body(JurisdictionWire::class.java)!!.constitutions.firstOrNull { it.slug == slug }

    /** Creates a jurisdiction-owned constitution with optional predecessor and interim status. */
    override fun createJurisdictionConstitution(id: UUID, slug: String, title: String, predecessorConstitutionId: UUID?, interim: Boolean): DownstreamConstitution =
        client.postJson("/jurisdictions/{id}/constitutions", mapOf("slug" to slug, "title" to title, "predecessorConstitutionId" to predecessorConstitutionId, "interim" to interim), DownstreamConstitution::class.java, id)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class JurisdictionWire(val jurisdiction: DownstreamJurisdiction, val constitutions: List<DownstreamConstitution> = emptyList())

    /** Loads country metadata, mapping HTTP 404 to null while propagating other downstream failures. */
    override fun getCountry(isoCode: String): DownstreamCountry? =
        try {
            client.get().uri("/countries/{iso}", isoCode).retrieve().body(DownstreamCountry::class.java)
        } catch (ex: RestClientResponseException) {
            if (ex.statusCode == HttpStatus.NOT_FOUND) null else throw ex
        }

    /** Creates a Catalog country using the supplied ISO code and name. */
    override fun createCountry(isoCode: String, name: String): DownstreamCountry =
        client.postJson("/countries", mapOf("isoCode" to isoCode, "name" to name), DownstreamCountry::class.java)

    /** Loads a country's constitution list and returns a slug match, mapping a missing country to null. */
    override fun findConstitution(isoCode: String, slug: String): DownstreamConstitution? {
        val detail = try {
            client.get().uri("/countries/{iso}", isoCode).retrieve().body(CountryDetailWire::class.java)
        } catch (ex: RestClientResponseException) {
            if (ex.statusCode == HttpStatus.NOT_FOUND) return null else throw ex
        } ?: return null
        return detail.constitutions.firstOrNull { it.slug == slug }
    }

    /** Returns the constitution's current structural settings revision for import pin checks. */
    override fun currentSettingsRevisionId(constitutionId: UUID): UUID =
        client.get().uri("/constitutions/{id}/settings", constitutionId)
            .retrieve().body(SettingsRevisionWire::class.java)!!.id

    /** Reads version metadata, mapping HTTP 404 to null while propagating other downstream failures. */
    override fun version(versionId: UUID): DownstreamVersion? = try {
        client.get().uri("/versions/{id}", versionId).retrieve().body(DownstreamVersion::class.java)
    } catch (ex: RestClientResponseException) {
        if (ex.statusCode == HttpStatus.NOT_FOUND) null else throw ex
    }

    /** Loads an outline from a specific settings revision. */
    override fun settingsOutline(constitutionId: UUID, revisionId: UUID): ImportOutline =
        client.get().uri("/constitutions/{id}/settings/{revisionId}", constitutionId, revisionId)
            .retrieve().body(SettingsRevisionWire::class.java)!!.outline.importOutline()

    /** Creates a country-owned constitution with the supplied identity, predecessor, and interim status. */
    override fun createConstitution(isoCode: String, slug: String, title: String, predecessorConstitutionId: UUID?, interim: Boolean): DownstreamConstitution =
        client.postJson(
            "/countries/{iso}/constitutions",
            mapOf("slug" to slug, "title" to title, "predecessorConstitutionId" to predecessorConstitutionId, "interim" to interim),
            DownstreamConstitution::class.java,
            isoCode,
        )

    /** Creates or reserves an import draft with its predecessor, structural-settings pin, and source evidence. */
    override fun createDraftVersion(
        constitutionId: UUID,
        versionLabel: String,
        effectiveDate: LocalDate?,
        languageCode: String,
        sourceUrl: String?,
        gazetteReference: String?,
        predecessorVersionId: UUID?,
        hopKind: String?,
        importJobId: UUID?,
        settingsRevisionId: UUID?,
        sourceEvidence: com.constitutionatlas.platform.SourceEvidence?,
    ): DownstreamVersion =
        client.postJson(
            "/constitutions/{id}/versions",
            mapOf(
                "versionLabel" to versionLabel,
                "effectiveDate" to effectiveDate,
                "languageCode" to languageCode,
                "sourceUrl" to sourceUrl,
                "gazetteReference" to gazetteReference,
                "predecessorVersionId" to predecessorVersionId,
                "hopKind" to hopKind,
                "importJobId" to importJobId,
                "publishAttemptId" to importJobId,
                "structuralSettingsRevisionId" to settingsRevisionId,
                "sourceEvidence" to sourceEvidence,
            ),
            DownstreamVersion::class.java,
            constitutionId,
        )

    /** Publishes the prepared Catalog version under the optional import job identity. */
    override fun publishVersion(versionId: UUID, importJobId: UUID?): DownstreamVersion =
        client.post()
            .uri("/versions/{id}/publish?importJobId={jobId}", versionId, importJobId)
            .retrieve()
            .body(DownstreamVersion::class.java)!!

    /** Replaces a constitution's structural outline with the supplied kind definitions. */
    override fun replaceOutline(constitutionId: UUID, kinds: List<ImportOutlineKind>) {
        client.putJson("/constitutions/{id}/content-outline", mapOf("kinds" to kinds), constitutionId)
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class CountryDetailWire(
        val constitutions: List<DownstreamConstitution> = emptyList(),
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class SettingsRevisionWire(val id: UUID, val outline: ReadOutline = ReadOutline())

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class ReadOutline(val kinds: List<ReadKind> = emptyList()) {
        /** Projects Catalog's read outline into the strict import-write DTO. */
        fun importOutline() = ImportOutline(kinds.map { it.importKind() })
    }

    /** Catalog adds derived read metadata; input DTOs deliberately reject unknown write fields. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class ReadKind(
        val kindCode: String,
        val displayLabel: String,
        val presentation: String = "section",
        val showLabel: Boolean = true,
        val showTitle: Boolean = false,
        val showKind: Boolean = false,
        val allowTextAlongsideChildren: Boolean = false,
        val titlePolicy: String = "optional",
        val labelPolicy: String = "optional",
        val labelPlacement: String = "before_title",
        val segmentation: String = "plain",
        val root: Boolean? = null,
        val allowedChildKinds: List<String>? = null,
        val sentenceDelimiters: List<String>? = null,
    ) {
        /** Copies supported kind fields into the import DTO, excluding Catalog-only read metadata. */
        fun importKind() = ImportOutlineKind(kindCode, displayLabel, presentation, showLabel, showTitle, showKind, allowTextAlongsideChildren, titlePolicy, labelPolicy, labelPlacement, segmentation, root, allowedChildKinds, sentenceDelimiters)
    }
}

class RestContentClient(
    contentUrl: String,
) : ContentClient {
    private val client: RestClient = restClient(contentUrl)

    /** Posts the approved generation and settings pin to Content's import-sealing endpoint. */
    override fun sealImport(versionId: UUID, attemptId: UUID, generation: Long, settingsRevisionId: UUID) {
        client.postJson("/versions/{id}/seal-import", mapOf("attemptId" to attemptId, "expectedGeneration" to generation, "settingsRevisionId" to settingsRevisionId), OrderedSnapshot::class.java, versionId)
    }

    /**
     * Writes an empty reserved snapshot or verifies fidelity of an existing snapshot, rejecting retries with
     * different persisted content.
     */
    override fun replaceRoots(versionId: UUID, roots: List<OrderedNodeWrite>, sourceVersionId: UUID?) {
        val persisted = snapshot(versionId)
        if (persisted.generation > 0) {
            com.constitutionatlas.platform.OrderedContentRules.requireValid(com.constitutionatlas.platform.OrderedContentRules.contentErrors(persisted.roots))
            check(com.constitutionatlas.platform.OrderedContentFidelity.matches(roots, persisted.roots)) { "Reserved draft already contains different persisted content; reconcile before retrying" }
            return
        }
        val source = sourceVersionId?.let(::snapshot)
        client.putJson("/versions/{id}/content", OrderedSnapshotWrite(expectedGeneration = 0, sourceVersionId = sourceVersionId, sourceGeneration = source?.generation, roots = roots), versionId)
    }

    /**
     * Writes legacy articles to an empty snapshot. Retries against an existing snapshot require equivalent
     * persisted roots.
     */
    override fun replaceArticles(versionId: UUID, articles: List<ImportArticle>) {
        val persisted = snapshot(versionId)
        if (persisted.generation > 0) {
            com.constitutionatlas.platform.OrderedContentRules.requireValid(com.constitutionatlas.platform.OrderedContentRules.contentErrors(persisted.roots))
            check(com.constitutionatlas.platform.OrderedContentFidelity.matches(com.constitutionatlas.ingestion.service.legacyImportRoots(articles), persisted.roots)) { "Reserved legacy draft already contains different persisted content; reconcile before retrying" }
            return
        }
        client.putJson("/versions/{id}/articles", articles, versionId)
    }

    /** Reads the requested version's ordered Content snapshot and requires a response body. */
    override fun snapshot(versionId: UUID): OrderedSnapshot =
        client.get().uri("/versions/{id}/content", versionId).retrieve().body(OrderedSnapshot::class.java)!!
}
