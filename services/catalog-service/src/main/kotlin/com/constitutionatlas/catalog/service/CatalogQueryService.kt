package com.constitutionatlas.catalog.service

import com.constitutionatlas.catalog.api.ConstitutionSummary
import com.constitutionatlas.catalog.api.ContentOutlineDto
import com.constitutionatlas.catalog.api.CountryDetail
import com.constitutionatlas.catalog.api.CountrySummary
import com.constitutionatlas.catalog.api.VersionDetail
import com.constitutionatlas.catalog.api.VersionSummary
import com.constitutionatlas.catalog.repo.CatalogRepository
import com.constitutionatlas.platform.NotFoundException
import org.springframework.stereotype.Service
import java.util.UUID

@Service
class CatalogQueryService(private val catalogRepository: CatalogRepository, private val settingsService: SettingsService) {
    /** Lists country summaries with their published version counts and latest version information. */
    fun listCountries(): List<CountrySummary> = catalogRepository.listCountries()

    /** Loads a country by ISO code and applies public or staff visibility to its constitutions. */
    fun getCountry(isoCode: String, includeUnpublished: Boolean = false): CountryDetail {
        val detail = catalogRepository.findCountryDetail(isoCode)
            ?: throw NotFoundException("Unknown country '$isoCode'")
        return detail.copy(constitutions = visibleConstitutions(detail.constitutions, includeUnpublished))
    }

    /** Lists the jurisdiction's constitutions, including unpublished ones when requested. */
    fun constitutions(jurisdictionId: UUID, includeUnpublished: Boolean = false): List<ConstitutionSummary> =
        visibleConstitutions(catalogRepository.listConstitutions(jurisdictionId), includeUnpublished)

    /**
     * Includes every constitution when [includeUnpublished] is set. Public listings select constitutions with
     * published versions and use the outline pinned to each public version.
     */
    private fun visibleConstitutions(
        constitutions: List<ConstitutionSummary>,
        includeUnpublished: Boolean,
    ): List<ConstitutionSummary> {
        if (includeUnpublished) return constitutions
        return constitutions.filter { it.versions.isNotEmpty() }.map { constitution ->
            constitution.copy(contentOutline = settingsService.forVersion(constitution.versions.firstOrNull { it.latestPublished }?.id ?: constitution.versions.last().id).outline)
        }
    }

    /** Returns the public tip, falling back to the last published listing entry when no tip is flagged. */
    fun publicVersionId(constitutionId: UUID): UUID? = catalogRepository.listPublishedPublicVersions(constitutionId).let { versions ->
        versions.firstOrNull { it.latestPublished }?.id ?: versions.lastOrNull()?.id
    }

    /** Lists the published editorial tip for each legal version of an existing constitution. */
    fun listVersions(constitutionId: UUID): List<VersionSummary> {
        if (!catalogRepository.constitutionExists(constitutionId)) {
            throw NotFoundException("Unknown constitution '$constitutionId'")
        }
        return catalogRepository.listPublishedPublicVersions(constitutionId)
    }

    /** Lists every published snapshot of an existing constitution, including earlier editorial revisions. */
    fun listAllPublishedVersions(constitutionId: UUID): List<VersionSummary> {
        if (!catalogRepository.constitutionExists(constitutionId)) {
            throw NotFoundException("Unknown constitution '$constitutionId'")
        }
        return catalogRepository.listAllPublishedVersions(constitutionId)
    }

    /**
     * Loads a version by its permalink. Every published snapshot keeps its public link even after it
     * leaves the listings (ADR 0005). Unpublished versions require [includeUnpublished].
     */
    fun getVersion(versionId: UUID, includeUnpublished: Boolean = false): VersionDetail =
        catalogRepository.findVersion(versionId)
            ?.takeIf { includeUnpublished || it.publicationStatus == "published" }
            ?: throw NotFoundException("Unknown version '$versionId'")

    /** Returns the stored outline for an existing constitution. */
    fun getOutline(constitutionId: UUID): ContentOutlineDto {
        if (!catalogRepository.constitutionExists(constitutionId)) {
            throw NotFoundException("Unknown constitution '$constitutionId'")
        }
        return catalogRepository.findOutline(constitutionId)
    }
}
