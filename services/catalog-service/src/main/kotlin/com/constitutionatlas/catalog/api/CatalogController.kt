package com.constitutionatlas.catalog.api

import com.constitutionatlas.catalog.client.WriteAccess
import com.constitutionatlas.catalog.service.CatalogQueryService
import com.constitutionatlas.catalog.service.CatalogWriteService
import com.constitutionatlas.catalog.service.ConstitutionMetadata
import com.constitutionatlas.catalog.service.ConstitutionMetadataService
import com.constitutionatlas.catalog.service.ConstitutionMetadataWrite
import com.constitutionatlas.catalog.service.LifecycleService
import com.constitutionatlas.catalog.service.ProvisionLifecycleService
import com.constitutionatlas.catalog.service.SettingsService
import com.constitutionatlas.catalog.service.WikiService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

@RestController
class CatalogController(
    private val catalogQueryService: CatalogQueryService,
    private val catalogWriteService: CatalogWriteService,
    private val writeAccess: WriteAccess,
    private val settingsService: SettingsService,
    private val metadataService: ConstitutionMetadataService,
    private val lifecycleService: LifecycleService,
    private val wikiService: WikiService,
    private val provisionLifecycleService: ProvisionLifecycleService,
) {
    /**
     * Lists countries with the count of published legal versions and the latest published version, when
     * available.
     */
    @GetMapping("/countries")
    fun listCountries(): List<CountrySummary> = catalogQueryService.listCountries()

    /** Returns the country and its constitutions, applying the caller's catalog visibility. */
    @GetMapping("/countries/{isoCode}")
    fun getCountry(@PathVariable isoCode: String, @RequestHeader(value = "Authorization", required = false) authorization: String?): CountryDetail =
        catalogQueryService.getCountry(isoCode, writeAccess.mayViewPrivateCatalog(authorization))

    /** Lists lifecycle events across a country's constitutions. */
    @GetMapping("/countries/{isoCode}/constitution-lifecycle")
    fun countryLifecycle(@PathVariable isoCode: String): List<LifecycleEvent> =
        lifecycleService.countryEvents(isoCode)

    /** Lists the dated lifecycle events for one constitution. */
    @GetMapping("/constitutions/{constitutionId}/lifecycle-events")
    fun constitutionLifecycle(@PathVariable constitutionId: UUID): List<LifecycleEvent> =
        lifecycleService.events(constitutionId)

    /** Resolves the constitution's status on the requested date, defaulting to today. */
    @GetMapping("/constitutions/{constitutionId}/lifecycle-status")
    fun constitutionLifecycleStatus(
        @PathVariable constitutionId: UUID,
        @RequestParam(required = false) on: LocalDate?,
    ): Map<String, String> =
        mapOf("status" to lifecycleService.status(constitutionId, on ?: LocalDate.now()))

    /** Lists provision-level events for the country's constitutions. */
    @GetMapping("/countries/{isoCode}/provision-lifecycle")
    fun countryProvisionLifecycle(@PathVariable isoCode: String): List<ProvisionLifecycleEvent> =
        provisionLifecycleService.countryEvents(isoCode)

    /** Lists events affecting individual provisions of this constitution. */
    @GetMapping("/constitutions/{constitutionId}/provision-events")
    fun constitutionProvisionLifecycle(@PathVariable constitutionId: UUID): List<ProvisionLifecycleEvent> =
        provisionLifecycleService.events(constitutionId)

    /** Appends a provision-level event with the catalog publisher as its author. */
    @PostMapping("/constitutions/{constitutionId}/provision-events")
    @ResponseStatus(HttpStatus.CREATED)
    fun appendProvisionLifecycle(
        @PathVariable constitutionId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: CreateProvisionLifecycleEvent,
    ): ProvisionLifecycleEvent =
        provisionLifecycleService.append(constitutionId, request, writeAccess.requireCatalogPublisher(authorization).id)

    /** Appends a constitution-wide lifecycle event on behalf of the authenticated publisher. */
    @PostMapping("/constitutions/{constitutionId}/lifecycle-events")
    @ResponseStatus(HttpStatus.CREATED)
    fun appendConstitutionLifecycle(
        @PathVariable constitutionId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: CreateLifecycleEvent,
    ): LifecycleEvent =
        lifecycleService.append(constitutionId, request, writeAccess.requireCatalogPublisher(authorization).id)

    /** Returns the target's currently published Wiki revision, if one exists. */
    @GetMapping("/wiki/{targetType}/{targetId}")
    fun publicWiki(@PathVariable targetType: String, @PathVariable targetId: UUID): WikiPageRevision? =
        wikiService.published(targetType, targetId)

    /** Records a publisher's revision to the source or note supporting a lifecycle event. */
    @PutMapping("/constitutions/{constitutionId}/lifecycle-events/{eventId}/evidence")
    fun reviseLifecycleEvidence(
        @PathVariable constitutionId: UUID,
        @PathVariable eventId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: ReviseLifecycleEvidence,
    ): LifecycleEvent = lifecycleService.reviseEvidence(constitutionId, eventId, request, writeAccess.requireCatalogPublisher(authorization).id)

    /** Returns a specific revision of the target's Wiki if it has been published. */
    @GetMapping("/wiki/{targetType}/{targetId}/revisions/{revisionId}")
    fun publicWikiRevision(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @PathVariable revisionId: UUID,
    ): WikiPageRevision? = wikiService.publishedRevision(targetType, targetId, revisionId)

    /**
     * Returns staff-visible revisions newest first. The default page contains up to 25 revisions and the
     * maximum page size is 100.
     */
    @GetMapping("/wiki/{targetType}/{targetId}/history")
    fun wikiHistory(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @RequestParam(defaultValue = "25") limit: Int,
        @RequestParam(defaultValue = "0") offset: Int,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): List<WikiPageRevision> {
        writeAccess.requireStaffCatalog(authorization)
        return wikiService.history(targetType, targetId, limit, offset)
    }

    /** Returns the working Wiki revision for a target after checking staff access. */
    @GetMapping("/wiki/{targetType}/{targetId}/draft")
    fun wikiDraft(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): WikiPageRevision? {
        writeAccess.requireStaffCatalog(authorization)
        return wikiService.draft(targetType, targetId)
    }

    /** Saves a Wiki draft and attributes the revision to the authenticated catalog writer. */
    @PutMapping("/wiki/{targetType}/{targetId}/draft")
    fun saveWiki(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: SaveWikiPage,
    ): WikiPageRevision =
        wikiService.save(targetType, targetId, request, writeAccess.requireCatalogWriter(authorization).id)

    /** Publishes the requested Wiki revision after checking publisher access. */
    @PostMapping("/wiki/{targetType}/{targetId}/publish")
    fun publishWiki(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: PublishWikiPage,
    ): WikiPageRevision {
        writeAccess.requireCatalogPublisher(authorization)
        return wikiService.publish(targetType, targetId, request.revisionId, authorization)
    }

    /** Lists public legal versions by default. Catalog staff may request all published editorial revisions. */
    @GetMapping("/constitutions/{constitutionId}/versions")
    fun listVersions(
        @PathVariable constitutionId: UUID,
        @RequestParam(required = false) listing: String?,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): List<VersionSummary> {
        val effectiveListing = listing ?: "public"
        return when (effectiveListing) {
            "public" -> catalogQueryService.listVersions(constitutionId)
            "all" -> {
                writeAccess.requireStaffCatalog(authorization)
                catalogQueryService.listAllPublishedVersions(constitutionId)
            }
            else -> throw IllegalArgumentException("listing must be public or all")
        }
    }

    /** Loads a version with the private catalog visibility granted to the caller. */
    @GetMapping("/versions/{versionId}")
    fun getVersion(@PathVariable versionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): VersionDetail =
        catalogQueryService.getVersion(versionId, writeAccess.mayViewPrivateCatalog(authorization))

    /**
     * Returns the working outline to callers with private catalog access. Public readers receive the outline
     * pinned to the constitution's public version.
     */
    @GetMapping("/constitutions/{constitutionId}/content-outline")
    fun getOutline(@PathVariable constitutionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): ContentOutlineDto =
        if (writeAccess.mayViewPrivateCatalog(authorization)) {
            catalogQueryService.getOutline(constitutionId)
        } else {
            settingsService.forVersion(publicVersionOrNotFound(constitutionId)).outline
        }

    /** Returns the constitution's descriptive catalog metadata. */
    @GetMapping("/constitutions/{constitutionId}/metadata")
    fun getMetadata(@PathVariable constitutionId: UUID): ConstitutionMetadata = metadataService.get(constitutionId)

    /** Applies the requested metadata changes after checking catalog write access. */
    @PutMapping("/constitutions/{constitutionId}/metadata")
    fun saveMetadata(@PathVariable constitutionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?, @RequestBody request: ConstitutionMetadataWrite): ConstitutionMetadata {
        writeAccess.requireCatalogWriter(authorization)
        return metadataService.save(constitutionId, request)
    }

    /**
     * Returns current settings to callers with private catalog access. Public readers receive the settings
     * pinned to the constitution's public version.
     */
    @GetMapping("/constitutions/{constitutionId}/settings")
    fun getSettings(@PathVariable constitutionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): SettingsRevision =
        if (writeAccess.mayViewPrivateCatalog(authorization)) {
            settingsService.current(constitutionId)
        } else {
            settingsService.forVersion(publicVersionOrNotFound(constitutionId))
        }

    /** Loads a constitution's settings revision. Public readers can access the revision pinned by its public version. */
    @GetMapping("/constitutions/{constitutionId}/settings/{revisionId}")
    fun getSettingsRevision(@PathVariable constitutionId: UUID, @PathVariable revisionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): SettingsRevision {
        if (!writeAccess.mayViewPrivateCatalog(authorization) && settingsService.forVersion(publicVersionOrNotFound(constitutionId)).id != revisionId) {
            throw com.constitutionatlas.platform.NotFoundException("Unknown settings revision '$revisionId'")
        }
        return settingsService.revision(constitutionId, revisionId)
    }

    /** Restores a prior settings revision using the writer's expected current revision. */
    @PostMapping("/constitutions/{constitutionId}/settings/{revisionId}/restore")
    fun restoreSettings(@PathVariable constitutionId: UUID, @PathVariable revisionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?, @RequestBody request: SettingsRestore): SettingsRevision {
        writeAccess.requireCatalogWriter(authorization)
        return settingsService.restore(constitutionId, revisionId, request.expectedRevisionId, authorization)
    }

    /** Returns the reader outline for a version after checking the caller can view it. */
    @GetMapping("/versions/{versionId}/reader-settings")
    fun getReaderSettings(@PathVariable versionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): ContentOutlineDto {
        getVersion(versionId, authorization)
        return settingsService.reader(versionId)
    }

    /** Returns the structural settings pinned to a version visible to the caller. */
    @GetMapping("/versions/{versionId}/settings")
    fun getVersionSettings(@PathVariable versionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): SettingsRevision {
        getVersion(versionId, authorization)
        return settingsService.forVersion(versionId)
    }

    /** Resolves the constitution's public version or raises the public catalog's not-found error. */
    private fun publicVersionOrNotFound(constitutionId: UUID): UUID =
        catalogQueryService.publicVersionId(constitutionId)
            ?: throw com.constitutionatlas.platform.NotFoundException("Unknown constitution '$constitutionId'")

    /** Checks the impact of proposed outline kinds for a catalog writer before saving. */
    @PostMapping("/constitutions/{constitutionId}/settings/preflight")
    fun preflightSettings(
        @PathVariable constitutionId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: ContentOutlineWrite,
    ): SettingsImpact {
        writeAccess.requireCatalogWriter(authorization)
        return settingsService.impact(constitutionId, request.kinds, authorization)
    }

    /** Saves the writer's settings request and returns the resulting revision. */
    @PutMapping("/constitutions/{constitutionId}/settings")
    fun saveSettings(
        @PathVariable constitutionId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: SettingsWrite,
    ): SettingsRevision {
        writeAccess.requireCatalogWriter(authorization)
        return settingsService.save(constitutionId, request, authorization)
    }

    /** Replaces the constitution's outline with the writer's requested node kinds. */
    @PutMapping("/constitutions/{constitutionId}/content-outline")
    fun putOutline(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable constitutionId: UUID,
        @RequestBody request: ContentOutlineWrite,
    ): OutlineUpdateResult {
        writeAccess.requireCatalogWriter(authorization)
        return catalogWriteService.replaceOutline(constitutionId, request.kinds, authorization)
    }

    /** Creates a catalog country from the writer's submitted ISO code and name. */
    @PostMapping("/countries")
    @ResponseStatus(HttpStatus.CREATED)
    fun createCountry(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: CreateCountryRequest,
    ): CountrySummary {
        writeAccess.requireCatalogWriter(authorization)
        return catalogWriteService.createCountry(request)
    }

    /** Creates a constitution under the country identified by ISO code after checking write access. */
    @PostMapping("/countries/{isoCode}/constitutions")
    @ResponseStatus(HttpStatus.CREATED)
    fun createConstitution(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable isoCode: String,
        @RequestBody request: CreateConstitutionRequest,
    ): ConstitutionSummary {
        writeAccess.requireCatalogWriter(authorization)
        return catalogWriteService.createConstitution(isoCode, request)
    }

    /** Creates a draft version for the constitution on behalf of a catalog writer. */
    @PostMapping("/constitutions/{constitutionId}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    fun createVersion(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable constitutionId: UUID,
        @RequestBody request: CreateVersionRequest,
    ): VersionCreated {
        writeAccess.requireCatalogWriter(authorization)
        return catalogWriteService.createDraftVersion(constitutionId, request)
    }

    /** Returns the version reserved by the given attempt ID. This lookup requires catalog write access. */
    @GetMapping("/publish-attempts/{attemptId}")
    fun publishAttempt(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable attemptId: UUID): VersionCreated {
        writeAccess.requireCatalogWriter(authorization)
        return catalogWriteService.publishAttempt(attemptId)
    }

    /**
     * Returns the version and attempt IDs after verifying that the same attempt holds both the import and
     * publication reservations.
     */
    @GetMapping("/versions/{versionId}/import-reservation")
    fun importReservation(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable versionId: UUID, @RequestParam attemptId: UUID): Map<String, UUID> {
        writeAccess.requireImportPublisher(authorization)
        catalogWriteService.requireImportReservation(versionId, attemptId)
        return mapOf("versionId" to versionId, "attemptId" to attemptId)
    }

    /** Publishes the version as the authenticated publisher, supplying the import job when present. */
    @PostMapping("/versions/{versionId}/publish")
    fun publishVersion(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable versionId: UUID,
        @RequestParam(required = false) importJobId: UUID?,
    ): VersionCreated {
        val actor = writeAccess.requireVersionPublisher(authorization)
        return catalogWriteService.publishVersion(versionId, actor, importJobId, authorization)
    }
}
