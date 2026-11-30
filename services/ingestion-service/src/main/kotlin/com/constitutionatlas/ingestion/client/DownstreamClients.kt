package com.constitutionatlas.ingestion.client

import com.constitutionatlas.ingestion.api.ImportArticle
import com.constitutionatlas.ingestion.api.ImportOutline
import com.constitutionatlas.ingestion.api.ImportOutlineKind
import com.constitutionatlas.platform.OrderedNodeWrite
import com.constitutionatlas.platform.OrderedSnapshot
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import java.time.LocalDate
import java.util.UUID

@JsonIgnoreProperties(ignoreUnknown = true)
data class DownstreamCountry(val id: UUID, val isoCode: String, val name: String)

@JsonIgnoreProperties(ignoreUnknown = true)
data class DownstreamConstitution(val id: UUID, val slug: String, val title: String)

@JsonIgnoreProperties(ignoreUnknown = true)
data class DownstreamSetupConstitution(val id: UUID, val settingsRevisionId: UUID)

/** Catalog guarantees that this atomic creation attempt has no persisted receipt or resource. */
class SetupCreationRejectedException : RuntimeException("Setup creation was rejected without saving changes")

@JsonIgnoreProperties(ignoreUnknown = true)
data class DownstreamVersion(
    val id: UUID,
    val constitutionId: UUID = UUID(0, 0),
    val publicationStatus: String = "draft",
    val versionLabel: String? = null,
    val sourceUrl: String? = null,
    val gazetteReference: String? = null,
    val effectiveDate: LocalDate? = null,
    val jurisdictionId: UUID? = null,
    val sourceEvidence: com.constitutionatlas.platform.SourceEvidence? = null,
    val languageCode: String? = null,
    val predecessorVersionId: UUID? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class DownstreamJurisdiction(val id: UUID, val name: String, val code: String? = null)

interface CatalogClient {
    /**
     * Creates a constitution using a recoverable operation identity. The default adapter rejects unsupported
     * setup creation.
     */
    fun createSetupConstitution(operationId: UUID, request: com.constitutionatlas.ingestion.api.SetupProposalRequest): DownstreamSetupConstitution = throw UnsupportedOperationException("Recoverable setup is unavailable")

    /** Loads a jurisdiction by identity. The default adapter rejects unsupported jurisdiction lookup. */
    fun getJurisdiction(id: UUID): DownstreamJurisdiction = throw UnsupportedOperationException("Jurisdiction lookup unavailable")

    /**
     * Finds a jurisdiction's constitution by slug, or null when absent. The default adapter rejects this
     * lookup.
     */
    fun findJurisdictionConstitution(id: UUID, slug: String): DownstreamConstitution? = throw UnsupportedOperationException("Jurisdiction lookup unavailable")

    /**
     * Creates a jurisdiction-owned constitution with optional predecessor and interim status. Unsupported
     * adapters reject the call.
     */
    fun createJurisdictionConstitution(id: UUID, slug: String, title: String, predecessorConstitutionId: UUID? = null, interim: Boolean = false): DownstreamConstitution = throw UnsupportedOperationException("Jurisdiction creation unavailable")

    /** Loads the country matching the ISO code, or null when it does not exist. */
    fun getCountry(isoCode: String): DownstreamCountry?

    /** Creates a Catalog country using the supplied ISO code and name. */
    fun createCountry(isoCode: String, name: String): DownstreamCountry

    /** Finds a country's constitution by slug, returning null when it is absent. */
    fun findConstitution(isoCode: String, slug: String): DownstreamConstitution?

    /** Returns the constitution's current structural settings revision for import pin checks. */
    fun currentSettingsRevisionId(constitutionId: UUID): UUID

    /** Loads version metadata when supported. The default adapter returns null. */
    fun version(versionId: UUID): DownstreamVersion? = null

    /** Loads an outline from a specific settings revision. The default adapter supplies an empty outline. */
    fun settingsOutline(constitutionId: UUID, revisionId: UUID): ImportOutline = ImportOutline()

    /** Creates a country-owned constitution with the supplied identity, predecessor, and interim status. */
    fun createConstitution(isoCode: String, slug: String, title: String, predecessorConstitutionId: UUID? = null, interim: Boolean = false): DownstreamConstitution

    /** Creates or reserves an import draft with its predecessor, structural-settings pin, and source evidence. */
    fun createDraftVersion(
        constitutionId: UUID,
        versionLabel: String,
        effectiveDate: LocalDate?,
        languageCode: String,
        sourceUrl: String?,
        gazetteReference: String?,
        predecessorVersionId: UUID? = null,
        hopKind: String? = null,
        importJobId: UUID? = null,
        settingsRevisionId: UUID? = null,
        sourceEvidence: com.constitutionatlas.platform.SourceEvidence? = null,
    ): DownstreamVersion

    /** Publishes the prepared Catalog version under the optional import job identity. */
    fun publishVersion(versionId: UUID, importJobId: UUID? = null): DownstreamVersion

    /** Replaces a constitution's structural outline with the supplied kind definitions. */
    fun replaceOutline(constitutionId: UUID, kinds: List<ImportOutlineKind>)
}

interface ContentClient {
    /**
     * Seals an import snapshot at the approved generation and settings revision. Unsupported adapters reject
     * the call.
     */
    fun sealImport(versionId: UUID, attemptId: UUID, generation: Long, settingsRevisionId: UUID): Unit = throw UnsupportedOperationException("Import publication sealing is unavailable")

    /** Writes legacy article content to the prepared version. */
    fun replaceArticles(versionId: UUID, articles: List<ImportArticle>)

    /** Writes ordered roots with optional source-version lineage. Unsupported adapters reject the call. */
    fun replaceRoots(versionId: UUID, roots: List<OrderedNodeWrite>, sourceVersionId: UUID? = null): Unit = throw UnsupportedOperationException("Ordered import is unavailable")

    /** Returns the ordered snapshot and revision pins for the requested version. */
    fun snapshot(versionId: UUID): OrderedSnapshot
}
