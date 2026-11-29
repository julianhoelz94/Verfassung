package com.constitutionatlas.catalog.repo

import com.constitutionatlas.catalog.api.ConstitutionSummary
import com.constitutionatlas.catalog.api.ContentOutlineDto
import com.constitutionatlas.catalog.api.CountryDetail
import com.constitutionatlas.catalog.api.CountrySummary
import com.constitutionatlas.catalog.api.NodeKindDto
import com.constitutionatlas.catalog.api.OutlineKindWrite
import com.constitutionatlas.catalog.api.VersionCreated
import com.constitutionatlas.catalog.api.VersionDetail
import com.constitutionatlas.catalog.api.VersionSummary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class CatalogRepository(private val jdbc: JdbcTemplate, private val mapper: tools.jackson.databind.ObjectMapper) {
    /** Records the import job that must authorize publication of this version. */
    fun holdImportedVersion(versionId: UUID, jobId: UUID) {
        jdbc.update("INSERT INTO import_publication_holds (version_id, import_job_id) VALUES (?, ?)", versionId, jobId)
    }

    /** Returns the job holding this version for import publication, if any. */
    fun importHold(versionId: UUID): UUID? = jdbc.query(
        "SELECT import_job_id FROM import_publication_holds WHERE version_id = ?",
        { rs, _ -> rs.getObject("import_job_id", UUID::class.java) },
        versionId,
    ).firstOrNull()

    /**
     * Lists countries by name, counting published legal versions once each. The latest version ID points
     * to its published editorial tip.
     */
    fun listCountries(): List<CountrySummary> =
        jdbc.query(
            """
            SELECT
              c.id,
              c.iso_code,
              c.name,
              latest.version_label AS latest_version_label,
              latest.effective_date AS latest_effective_date,
              latest.id AS latest_version_id,
              COALESCE(counts.version_count, 0) AS version_count
            FROM countries c
            LEFT JOIN LATERAL (
              SELECT tip.id, legal.version_label, legal.effective_date
              FROM constitutions cons
              JOIN constitution_versions legal ON legal.constitution_id = cons.id
              JOIN LATERAL (
                SELECT cv.id
                FROM constitution_versions cv
                WHERE cv.legal_version_id = legal.id
                  AND cv.publication_status = 'published'
                  AND NOT EXISTS (
                    SELECT 1
                    FROM constitution_versions successor
                    WHERE successor.legal_version_id = cv.legal_version_id
                      AND successor.editorial_predecessor_version_id = cv.id
                      AND successor.publication_status = 'published'
                  )
                ORDER BY cv.effective_date DESC NULLS LAST, cv.version_label DESC
                LIMIT 1
              ) tip ON TRUE
              WHERE cons.country_id = c.id
                AND legal.publication_status = 'published'
                AND legal.hop_kind IN ('initial', 'legal')
                AND NOT EXISTS (
                  SELECT 1
                  FROM constitution_versions suc
                  JOIN constitution_versions pred ON pred.id = suc.legal_predecessor_version_id
                  WHERE suc.hop_kind = 'legal'
                    AND suc.publication_status = 'published'
                    AND pred.legal_version_id = legal.id
                )
              ORDER BY legal.effective_date DESC NULLS LAST, legal.version_label DESC
              LIMIT 1
            ) latest ON TRUE
            LEFT JOIN (
              SELECT cons.country_id, COUNT(*)::int AS version_count
              FROM constitutions cons
              JOIN constitution_versions cv ON cv.constitution_id = cons.id
              WHERE cv.publication_status = 'published'
                AND cv.hop_kind IN ('initial', 'legal')
              GROUP BY cons.country_id
            ) counts ON counts.country_id = c.id
            ORDER BY c.name
            """.trimIndent(),
            countryListMapper,
        )

    /** Looks up a country by uppercased ISO code and loads its directly attached constitutions. */
    fun findCountryDetail(isoCode: String): CountryDetail? {
        val country = jdbc.query(
            """
            SELECT id, iso_code, name
            FROM countries
            WHERE iso_code = ?
            """.trimIndent(),
            countryIdNameMapper,
            isoCode.uppercase(),
        ).firstOrNull() ?: return null

        return CountryDetail(country.id, country.isoCode, country.name, listConstitutions(country.id))
    }

    /** Lists a jurisdiction's constitutions by title with their public versions, outlines and lifecycle states. */
    fun listConstitutions(jurisdictionId: UUID): List<ConstitutionSummary> = jdbc.query(
        """
        SELECT id, slug, title, predecessor_constitution_id, interim
        FROM constitutions
        WHERE jurisdiction_id = ?
        ORDER BY title
        """.trimIndent(),
        { rs, _ ->
            arrayOf<Any?>(
                rs.getObject("id", UUID::class.java),
                rs.getString("slug"),
                rs.getString("title"),
                rs.getObject("predecessor_constitution_id", UUID::class.java),
                rs.getBoolean("interim"),
            )
        },
        jurisdictionId,
    ).map { row ->
        val id = row[0] as UUID
        ConstitutionSummary(
            id,
            row[1] as String,
            row[2] as String,
            findLegalTipEditorialTipId(id, publishedOnly = true),
            listPublishedPublicVersions(id),
            findOutline(id),
            row[3] as UUID?,
            row[4] as Boolean,
            lifecycleStatus(id),
        )
    }

    /** Returns one public summary per published legal version, using its latest published editorial revision. */
    fun listPublishedPublicVersions(constitutionId: UUID): List<VersionSummary> {
        val tipId = findLegalTipEditorialTipId(constitutionId, publishedOnly = true)
        val versions =
            jdbc.query(
                """
                SELECT tip.id,
                       legal.version_label, legal.effective_date, legal.language_code, legal.source_url,
                       legal.gazette_reference, legal.source_evidence, legal.provenance, legal.verification_state,
                       legal.verified_by, legal.verified_at,
                       legal.legal_predecessor_version_id AS predecessor_version_id,
                       legal.hop_kind, 'public' AS listing,
                       legal.id AS legal_version_id,
                       tip.id AS current_version_id,
                       legal.legal_predecessor_version_id,
                       NULL::uuid AS editorial_predecessor_version_id,
                       NULL::text AS publication_comment
                FROM constitution_versions legal
                JOIN LATERAL (
                  SELECT cv.id
                  FROM constitution_versions cv
                  WHERE cv.legal_version_id = legal.id
                    AND cv.publication_status = 'published'
                    AND NOT EXISTS (
                      SELECT 1
                      FROM constitution_versions successor
                      WHERE successor.legal_version_id = cv.legal_version_id
                        AND successor.editorial_predecessor_version_id = cv.id
                        AND successor.publication_status = 'published'
                    )
                  ORDER BY cv.effective_date DESC NULLS LAST, cv.version_label DESC
                  LIMIT 1
                ) tip ON TRUE
                WHERE legal.constitution_id = ?
                  AND legal.publication_status = 'published'
                  AND legal.hop_kind IN ('initial', 'legal')
                ORDER BY legal.effective_date NULLS LAST, legal.version_label
                """.trimIndent(),
                versionMapper,
                constitutionId,
            )
        return versions.map { version ->
            version.copy(latestPublished = tipId != null && version.currentVersionId == tipId)
        }
    }

    /** Returns each published revision, including editorial corrections, with its current published editorial tip. */
    fun listAllPublishedVersions(constitutionId: UUID): List<VersionSummary> {
        val tipId = findLegalTipEditorialTipId(constitutionId, publishedOnly = true)
        val versions =
            jdbc.query(
                """
                SELECT cv.id, cv.version_label, cv.effective_date, cv.language_code, cv.source_url,
                       cv.gazette_reference, cv.source_evidence, cv.provenance, cv.verification_state, cv.verified_by,
                       cv.verified_at, cv.predecessor_version_id, cv.hop_kind, cv.listing, cv.publication_comment,
                       cv.legal_version_id,
                       tip.id AS current_version_id,
                       cv.legal_predecessor_version_id,
                       cv.editorial_predecessor_version_id
                FROM constitution_versions cv
                JOIN LATERAL (
                  SELECT t.id
                  FROM constitution_versions t
                  WHERE t.legal_version_id = cv.legal_version_id
                    AND t.publication_status = 'published'
                    AND NOT EXISTS (
                      SELECT 1
                      FROM constitution_versions successor
                      WHERE successor.legal_version_id = t.legal_version_id
                        AND successor.editorial_predecessor_version_id = t.id
                        AND successor.publication_status = 'published'
                    )
                  ORDER BY t.effective_date DESC NULLS LAST, t.version_label DESC
                  LIMIT 1
                ) tip ON TRUE
                WHERE cv.constitution_id = ?
                  AND cv.publication_status = 'published'
                ORDER BY cv.effective_date NULLS LAST, cv.version_label
                """.trimIndent(),
                versionMapper,
                constitutionId,
            )
        return versions.map { version ->
            version.copy(latestPublished = tipId != null && version.id == tipId)
        }
    }

    /** Finds an editorial revision with no successor for the legal version, optionally considering only published revisions. */
    fun findEditorialTipId(legalVersionId: UUID, publishedOnly: Boolean = false): UUID? {
        val publishedClause = if (publishedOnly) "AND cv.publication_status = 'published'" else ""
        val successorPublished = if (publishedOnly) "AND successor.publication_status = 'published'" else ""
        return jdbc.query(
            """
            SELECT cv.id
            FROM constitution_versions cv
            WHERE cv.legal_version_id = ?
              $publishedClause
              AND NOT EXISTS (
                SELECT 1
                FROM constitution_versions successor
                WHERE successor.legal_version_id = cv.legal_version_id
                  AND successor.editorial_predecessor_version_id = cv.id
                  $successorPublished
              )
            ORDER BY cv.effective_date DESC NULLS LAST, cv.version_label DESC
            LIMIT 1
            """.trimIndent(),
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            legalVersionId,
        ).firstOrNull()
    }

    /** Resolves the current legal identity and then its editorial tip using the same publication filter. */
    fun findLegalTipEditorialTipId(constitutionId: UUID, publishedOnly: Boolean = false): UUID? {
        val legalId = findLegalTipId(constitutionId, publishedOnly) ?: return null
        return findEditorialTipId(legalId, publishedOnly)
    }

    /** Finds the constitution's legal version without a legal successor under the selected publication filter. */
    fun findLegalTipId(constitutionId: UUID, publishedOnly: Boolean = false): UUID? {
        val publishedLegal = if (publishedOnly) "AND legal.publication_status = 'published'" else ""
        val publishedSuc = if (publishedOnly) "AND suc.publication_status = 'published'" else ""
        return jdbc.query(
            """
            SELECT legal.id
            FROM constitution_versions legal
            WHERE legal.constitution_id = ?
              AND legal.hop_kind IN ('initial', 'legal')
              $publishedLegal
              AND NOT EXISTS (
                SELECT 1
                FROM constitution_versions suc
                JOIN constitution_versions pred ON pred.id = suc.legal_predecessor_version_id
                WHERE suc.hop_kind = 'legal'
                  $publishedSuc
                  AND pred.legal_version_id = legal.id
              )
            ORDER BY legal.effective_date DESC NULLS LAST, legal.version_label DESC
            LIMIT 1
            """.trimIndent(),
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            constitutionId,
        ).firstOrNull()
    }

    /** Returns the current published editorial revision of the constitution's published legal tip. */
    fun findChainTipId(constitutionId: UUID): UUID? =
        findLegalTipEditorialTipId(constitutionId, publishedOnly = true)

    /** Returns the constitution owning a version, or null if the version does not exist. */
    fun findVersionConstitutionId(versionId: UUID): UUID? =
        jdbc.query(
            "SELECT constitution_id FROM constitution_versions WHERE id = ?",
            { rs, _ -> rs.getObject("constitution_id", UUID::class.java) },
            versionId,
        ).firstOrNull()

    /** Checks whether the given ID identifies a stored constitution. */
    fun constitutionExists(constitutionId: UUID): Boolean {
        val count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM constitutions WHERE id = ?",
            Int::class.java,
            constitutionId,
        )
        return (count ?: 0) > 0
    }

    /** Locks the constitution row for the current transaction and reports whether it exists. */
    fun lockConstitution(constitutionId: UUID): Boolean =
        jdbc.query(
            "SELECT id FROM constitutions WHERE id = ? FOR UPDATE",
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            constitutionId,
        ).isNotEmpty()

    /** Finds a country's ID and name using its case-normalized ISO code. */
    fun findCountrySummary(isoCode: String): CountrySummary? =
        jdbc.query(
            "SELECT id, iso_code, name FROM countries WHERE iso_code = ?",
            countryIdNameMapper,
            isoCode.uppercase(),
        ).firstOrNull()

    /** Assigns a country ID and stores its ISO code in uppercase. */
    fun insertCountry(isoCode: String, name: String): CountrySummary {
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO countries (id, iso_code, name) VALUES (?, ?, ?)",
            id,
            isoCode.uppercase(),
            name,
        )
        return CountrySummary(id, isoCode.uppercase(), name)
    }

    /** Resolves both current slugs and historical aliases within one jurisdiction. */
    fun findConstitutionId(jurisdictionId: UUID, slug: String): UUID? =
        jdbc.query(
            "SELECT constitution_id AS id FROM constitution_slug_aliases WHERE jurisdiction_id = ? AND slug = ? UNION SELECT id FROM constitutions WHERE jurisdiction_id = ? AND slug = ?",
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            jurisdictionId,
            slug,
            jurisdictionId,
            slug,
        ).firstOrNull()

    /** Returns the jurisdiction that directly owns the constitution. */
    fun constitutionJurisdictionId(constitutionId: UUID): UUID? =
        jdbc.query(
            "SELECT jurisdiction_id FROM constitutions WHERE id = ?",
            { rs, _ -> rs.getObject("jurisdiction_id", UUID::class.java) },
            constitutionId,
        ).firstOrNull()

    /** Returns the displayed status on the given date, marking approximate events as uncertain. */
    fun lifecycleStatus(constitutionId: UUID, on: java.time.LocalDate = java.time.LocalDate.now()): String =
        lifecycleState(constitutionId, on, showApproximateAsUncertain = true)

    /** Returns the legal state implied by the last event on or before the given date, including approximate dates. */
    fun lifecycleLegalStatus(constitutionId: UUID, on: java.time.LocalDate): String =
        lifecycleState(constitutionId, on, showApproximateAsUncertain = false)

    /**
     * Uses the most recent event on or before the requested date, returning unknown when no event
     * applies. Display status can mark an approximate event as uncertain.
     */
    private fun lifecycleState(constitutionId: UUID, on: java.time.LocalDate, showApproximateAsUncertain: Boolean): String =
        jdbc.query(
            """
            SELECT event_type, date_certainty
            FROM constitution_lifecycle_events
            WHERE constitution_id = ? AND event_date <= ?
            ORDER BY event_date DESC, created_at DESC
            LIMIT 1
            """.trimIndent(),
            { rs, _ -> rs.getString("event_type") to rs.getString("date_certainty") },
            constitutionId,
            java.sql.Date.valueOf(on),
        ).firstOrNull()?.let { (eventType, certainty) ->
            if (showApproximateAsUncertain && certainty == "approximate") return@let "uncertain"
            when (eventType) {
                "adopted" -> "awaiting_commencement"
                "commenced", "restored" -> "in_force"
                "suspended" -> "suspended"
                "repealed" -> "repealed"
                else -> "unknown"
            }
        } ?: "unknown"

    /** Creates the jurisdiction's constitution with its predecessor and interim status. */
    fun insertConstitution(jurisdictionId: UUID, slug: String, title: String, predecessorId: UUID?, interim: Boolean): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO constitutions (id, jurisdiction_id, slug, title, predecessor_constitution_id, interim) VALUES (?, ?, ?, ?, ?, ?)",
            id,
            jurisdictionId,
            slug,
            title,
            predecessorId,
            interim,
        )
        insertDefaultOutline(id)
        return id
    }

    /** Installs the default article node kind for a new constitution. */
    fun insertDefaultOutline(constitutionId: UUID) {
        jdbc.update(
            """
            INSERT INTO constitution_node_kinds (
              id, constitution_id, kind_code, display_label, sort_order, may_hold_text, may_hold_children,
              presentation, show_label, show_title, show_kind, is_root
            ) VALUES (?, ?, 'article', 'Article', 1, TRUE, FALSE, 'section', TRUE, TRUE, TRUE, TRUE)
            """.trimIndent(),
            UUID.randomUUID(),
            constitutionId,
        )
    }

    /** Reconstructs the ordered node kinds and their permitted child kinds from the outline tables. */
    fun findOutline(constitutionId: UUID): ContentOutlineDto {
        val edges = jdbc.query(
            """
            SELECT e.parent_kind_code, e.child_kind_code
            FROM constitution_node_kind_edges e
            JOIN constitution_node_kinds child ON child.constitution_id = e.constitution_id AND child.kind_code = e.child_kind_code
            WHERE e.constitution_id = ?
            ORDER BY child.sort_order
            """.trimIndent(),
            { rs, _ -> rs.getString("parent_kind_code") to rs.getString("child_kind_code") },
            constitutionId,
        ).groupBy({ it.first }, { it.second })
        val kinds = jdbc.query(
            """
            SELECT kind_code, display_label, sort_order, may_hold_text, may_hold_children,
                   presentation, show_label, show_title, show_kind, allow_text_alongside_children,
                   title_policy, label_policy, label_placement, segmentation, is_root, sentence_delimiters
            FROM constitution_node_kinds
            WHERE constitution_id = ?
            ORDER BY sort_order
            """.trimIndent(),
            { rs, _ ->
                val code = rs.getString("kind_code")
                NodeKindDto(
                    kindCode = code,
                    displayLabel = rs.getString("display_label"),
                    sortOrder = rs.getInt("sort_order"),
                    mayHoldText = rs.getBoolean("may_hold_text"),
                    mayHoldChildren = rs.getBoolean("may_hold_children"),
                    allowedChildKinds = edges[code].orEmpty(),
                    presentation = rs.getString("presentation"),
                    showLabel = rs.getBoolean("show_label"),
                    showTitle = rs.getBoolean("show_title"),
                    showKind = rs.getBoolean("show_kind"),
                    allowTextAlongsideChildren = rs.getBoolean("allow_text_alongside_children"),
                    titlePolicy = rs.getString("title_policy"),
                    labelPolicy = rs.getString("label_policy"),
                    labelPlacement = rs.getString("label_placement"),
                    segmentation = rs.getString("segmentation"),
                    root = rs.getBoolean("is_root"),
                    sentenceDelimiters = (rs.getArray("sentence_delimiters").array as Array<*>).map { it.toString() },
                )
            },
            constitutionId,
        )
        return ContentOutlineDto(kinds)
    }

    /** Returns IDs for every version of the constitution regardless of publication status. */
    fun listAllVersionIds(constitutionId: UUID): List<UUID> =
        jdbc.query(
            "SELECT id FROM constitution_versions WHERE constitution_id = ?",
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            constitutionId,
        )

    /** Rebuilds the constitution's node kinds and child-kind edges in the supplied order. */
    fun replaceOutline(constitutionId: UUID, kinds: List<OutlineKindWrite>) {
        jdbc.update("DELETE FROM constitution_node_kind_edges WHERE constitution_id = ?", constitutionId)
        jdbc.update("DELETE FROM constitution_node_kinds WHERE constitution_id = ?", constitutionId)
        kinds.forEachIndexed { index, kind ->
            val children = kind.allowedChildKinds.orEmpty()
            jdbc.update(
                """
                INSERT INTO constitution_node_kinds (
                  id, constitution_id, kind_code, display_label, sort_order, may_hold_text, may_hold_children,
                  presentation, show_label, show_title, show_kind, allow_text_alongside_children,
                  title_policy, label_policy, label_placement, segmentation, is_root, sentence_delimiters
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                constitutionId,
                kind.kindCode,
                kind.displayLabel,
                index + 1,
                children.isEmpty() || kind.allowTextAlongsideChildren,
                children.isNotEmpty(),
                kind.presentation,
                kind.showLabel,
                kind.showTitle,
                kind.showKind,
                kind.allowTextAlongsideChildren,
                kind.titlePolicy,
                kind.labelPolicy,
                kind.labelPlacement,
                kind.segmentation,
                kind.root == true,
                kind.sentenceDelimiters.toTypedArray(),
            )
        }
        kinds.forEach { parent ->
            parent.allowedChildKinds.orEmpty().forEach { child ->
                jdbc.update(
                    """
                INSERT INTO constitution_node_kind_edges (constitution_id, parent_kind_code, child_kind_code)
                VALUES (?, ?, ?)
                    """.trimIndent(),
                    constitutionId,
                    parent.kindCode,
                    child,
                )
            }
        }
    }

    /** Checks for a duplicate version label within this constitution. */
    fun versionLabelExists(constitutionId: UUID, versionLabel: String): Boolean {
        val count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM constitution_versions WHERE constitution_id = ? AND version_label = ?",
            Int::class.java,
            constitutionId,
            versionLabel,
        )
        return (count ?: 0) > 0
    }

    /** Persists a draft with both predecessor axes and records a separate source when a URL or gazette reference exists. */
    fun insertDraftVersion(
        id: UUID,
        constitutionId: UUID,
        versionLabel: String,
        effectiveDate: java.time.LocalDate?,
        languageCode: String,
        sourceUrl: String?,
        gazetteReference: String?,
        publicationComment: String?,
        predecessorVersionId: UUID?,
        hopKind: String,
        listing: String,
        legalVersionId: UUID,
        legalPredecessorVersionId: UUID?,
        editorialPredecessorVersionId: UUID?,
        sourceEvidence: com.constitutionatlas.platform.SourceEvidence? = null,
    ): UUID {
        jdbc.update(
            """
            INSERT INTO constitution_versions (
              id, constitution_id, version_label, effective_date, publication_status,
              language_code, source_url, gazette_reference, provenance, verification_state,
              predecessor_version_id, hop_kind, listing, publication_comment,
              legal_version_id, legal_predecessor_version_id, editorial_predecessor_version_id, source_evidence
            ) VALUES (?, ?, ?, ?, 'draft', ?, ?, ?, 'imported', 'unverified', ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
            """.trimIndent(),
            id,
            constitutionId,
            versionLabel,
            effectiveDate?.let { java.sql.Date.valueOf(it) },
            languageCode,
            sourceUrl,
            gazetteReference,
            predecessorVersionId,
            hopKind,
            listing,
            publicationComment,
            legalVersionId,
            legalPredecessorVersionId,
            editorialPredecessorVersionId,
            sourceEvidence?.let(mapper::writeValueAsString),
        )
        if (!sourceUrl.isNullOrBlank() || !gazetteReference.isNullOrBlank()) {
            jdbc.update(
                """
                INSERT INTO constitution_sources (
                  id, constitution_version_id, source_url, gazette_reference, provenance, verification_state
                ) VALUES (?, ?, ?, ?, 'imported', 'unverified')
                """.trimIndent(),
                UUID.randomUUID(),
                id,
                sourceUrl,
                gazetteReference,
            )
        }
        return id
    }

    /** Marks the version published and reports whether a matching row was updated. */
    fun publishVersion(versionId: UUID): Boolean =
        jdbc.update(
            "UPDATE constitution_versions SET publication_status = 'published' WHERE id = ?",
            versionId,
        ) > 0

    /** Projects a stored version into the creation response, including its legal and editorial ancestry. */
    fun findVersionCreated(versionId: UUID): VersionCreated? =
        findVersion(versionId)?.let {
            VersionCreated(
                it.id,
                it.constitutionId,
                it.versionLabel,
                it.publicationStatus,
                it.predecessorVersionId,
                it.hopKind,
                it.listing,
                it.legalVersionId,
                it.currentVersionId,
                it.legalPredecessorVersionId,
                it.editorialPredecessorVersionId,
            )
        }

    /** Loads a version's ancestry, current editorial tip, jurisdiction and source evidence. */
    fun findVersion(versionId: UUID): VersionDetail? =
        jdbc.query(
            """
            SELECT cv.id, cv.constitution_id, cv.version_label, cv.publication_status, cv.effective_date,
                   cv.language_code, cv.predecessor_version_id, cv.hop_kind, cv.listing,
                   cv.legal_version_id,
                   tip.id AS current_version_id,
                   cv.legal_predecessor_version_id,
                   cv.editorial_predecessor_version_id, country.iso_code AS country_code, constitution.jurisdiction_id,
                   cv.source_url, cv.gazette_reference, cv.source_evidence
            FROM constitution_versions cv
            JOIN constitutions constitution ON constitution.id = cv.constitution_id
            LEFT JOIN countries country ON country.id = constitution.country_id
            LEFT JOIN LATERAL (
              SELECT t.id
              FROM constitution_versions t
              WHERE t.legal_version_id = cv.legal_version_id
                AND t.publication_status = 'published'
                AND NOT EXISTS (
                  SELECT 1
                  FROM constitution_versions successor
                  WHERE successor.legal_version_id = t.legal_version_id
                    AND successor.editorial_predecessor_version_id = t.id
                    AND successor.publication_status = 'published'
                )
              ORDER BY t.effective_date DESC NULLS LAST, t.version_label DESC
              LIMIT 1
            ) tip ON TRUE
            WHERE cv.id = ?
            """.trimIndent(),
            versionDetailMapper,
            versionId,
        ).firstOrNull()

    private val countryIdNameMapper = RowMapper { rs, _ ->
        CountrySummary(
            id = rs.getObject("id", UUID::class.java),
            isoCode = rs.getString("iso_code"),
            name = rs.getString("name"),
        )
    }

    private val countryListMapper = RowMapper { rs, _ ->
        CountrySummary(
            id = rs.getObject("id", UUID::class.java),
            isoCode = rs.getString("iso_code"),
            name = rs.getString("name"),
            latestVersionLabel = rs.getString("latest_version_label"),
            latestEffectiveDate = rs.getDate("latest_effective_date")?.toLocalDate(),
            latestVersionId = rs.getObject("latest_version_id", UUID::class.java),
            versionCount = rs.getInt("version_count"),
        )
    }

    private val versionMapper = RowMapper { rs, _ ->
        VersionSummary(
            id = rs.getObject("id", UUID::class.java),
            versionLabel = rs.getString("version_label"),
            effectiveDate = rs.getDate("effective_date")?.toLocalDate(),
            languageCode = rs.getString("language_code"),
            sourceEvidence = rs.getString("source_evidence")?.let { mapper.readValue(it, com.constitutionatlas.platform.SourceEvidence::class.java) },
            sourceUrl = rs.getString("source_url"),
            gazetteReference = rs.getString("gazette_reference"),
            provenance = rs.getString("provenance"),
            verificationState = rs.getString("verification_state"),
            verifiedBy = rs.getString("verified_by"),
            verifiedAt = rs.getTimestamp("verified_at")?.toInstant()?.atOffset(java.time.ZoneOffset.UTC),
            predecessorVersionId = rs.getObject("predecessor_version_id", UUID::class.java),
            hopKind = rs.getString("hop_kind"),
            listing = rs.getString("listing"),
            legalVersionId = rs.getObject("legal_version_id", UUID::class.java),
            currentVersionId = rs.getObject("current_version_id", UUID::class.java),
            legalPredecessorVersionId = rs.getObject("legal_predecessor_version_id", UUID::class.java),
            editorialPredecessorVersionId = rs.getObject("editorial_predecessor_version_id", UUID::class.java),
            publicationComment = rs.getString("publication_comment"),
        )
    }

    private val versionDetailMapper = RowMapper { rs, _ ->
        VersionDetail(
            sourceEvidence = rs.getString("source_evidence")?.let { mapper.readValue(it, com.constitutionatlas.platform.SourceEvidence::class.java) },
            sourceUrl = rs.getString("source_url"),
            gazetteReference = rs.getString("gazette_reference"),
            countryCode = rs.getString("country_code"),
            jurisdictionId = rs.getObject("jurisdiction_id", UUID::class.java),
            id = rs.getObject("id", UUID::class.java),
            constitutionId = rs.getObject("constitution_id", UUID::class.java),
            versionLabel = rs.getString("version_label"),
            publicationStatus = rs.getString("publication_status"),
            effectiveDate = rs.getDate("effective_date")?.toLocalDate(),
            languageCode = rs.getString("language_code"),
            predecessorVersionId = rs.getObject("predecessor_version_id", UUID::class.java),
            hopKind = rs.getString("hop_kind"),
            listing = rs.getString("listing"),
            legalVersionId = rs.getObject("legal_version_id", UUID::class.java),
            currentVersionId = rs.getObject("current_version_id", UUID::class.java),
            legalPredecessorVersionId = rs.getObject("legal_predecessor_version_id", UUID::class.java),
            editorialPredecessorVersionId = rs.getObject("editorial_predecessor_version_id", UUID::class.java),
        )
    }
}
