package com.constitutionatlas.search.repo

import com.constitutionatlas.search.api.CountryFacet
import com.constitutionatlas.search.api.DateFacet
import com.constitutionatlas.search.api.SearchFacets
import com.constitutionatlas.search.api.SearchHit
import com.constitutionatlas.search.api.SearchPage
import com.constitutionatlas.search.api.SearchQuery
import com.constitutionatlas.search.api.VersionFacet
import com.constitutionatlas.search.client.IndexableArticle
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.Date
import java.util.UUID

@Repository
class SearchRepository(private val jdbcTemplate: JdbcTemplate) {
    /** Readers retain the committed index while one rebuild fetches and replaces its snapshot. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lockForRebuild() {
        jdbcTemplate.execute("LOCK TABLE search_documents IN SHARE ROW EXCLUSIVE MODE")
    }

    /** Replaces all search documents and advances the synchronization generation in the same transaction. */
    @Transactional
    fun replaceAll(documents: List<IndexableArticle>) {
        jdbcTemplate.update("DELETE FROM search_documents")
        for (doc in documents) {
            jdbcTemplate.update(
                """
                INSERT INTO search_documents (
                  document_id, version_id, country_code, country_name, constitution_title, version_label,
                  effective_date, article_number, title, body, language_code, jurisdiction_id, jurisdiction_name, historical
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                doc.articleId,
                doc.versionId,
                doc.countryCode,
                doc.countryName,
                doc.constitutionTitle,
                doc.versionLabel,
                doc.effectiveDate?.let { Date.valueOf(it) },
                doc.articleNumber,
                doc.title,
                doc.body,
                doc.languageCode,
                doc.jurisdictionId,
                doc.jurisdictionName,
                doc.historical,
            )
        }
        jdbcTemplate.update(
            """
            INSERT INTO index_sync_state (source, last_synced_at, document_count, status)
            VALUES ('content', NOW(), ?, 'ready')
            ON CONFLICT (source) DO UPDATE SET
              last_synced_at = EXCLUDED.last_synced_at,
              document_count = EXCLUDED.document_count,
              status = EXCLUDED.status,
              generation = index_sync_state.generation + 1
            """.trimIndent(),
            documents.size,
        )
    }

    /**
     * Returns ranked, filtered hits and their total from one index generation. Blank queries return an empty
     * page.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun search(query: SearchQuery): SearchPage {
        val generation = jdbcTemplate.queryForObject("SELECT COALESCE(MAX(generation), 0) FROM index_sync_state WHERE source = 'content'", Long::class.java) ?: 0L
        if (query.text.isBlank()) {
            return SearchPage(hits = emptyList(), total = 0, limit = query.limit, offset = query.offset, indexGeneration = generation)
        }
        val tsQuery = "plainto_tsquery('simple', ?) || plainto_tsquery('german', ?)"
        val filterSql =
            """
            FROM search_documents
            WHERE tsv @@ ($tsQuery)
              AND (?::text IS NULL OR country_code = ?)
              AND (?::uuid IS NULL OR version_id = ?)
              AND (?::uuid IS NULL OR jurisdiction_id = ?)
              AND (?::date IS NULL OR effective_date = ?)
            """.trimIndent()
        val filterArgs =
            arrayOf<Any?>(
                query.text,
                query.text,
                query.countryCode,
                query.countryCode,
                query.versionId,
                query.versionId,
                query.jurisdictionId,
                query.jurisdictionId,
                query.effectiveDate?.let { Date.valueOf(it) },
                query.effectiveDate?.let { Date.valueOf(it) },
            )
        val total =
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*)::int $filterSql",
                Int::class.java,
                *filterArgs,
            ) ?: 0
        val hits =
            jdbcTemplate.query(
                """
                SELECT document_id, version_id, country_code, constitution_title, version_label, jurisdiction_id, jurisdiction_name, historical,
                       effective_date, article_number, title,
                       ts_headline(
                         'simple',
                         body,
                         plainto_tsquery('simple', ?) || plainto_tsquery('german', ?),
                         'MaxWords=24, MinWords=12, StartSel=<mark>, StopSel=</mark>'
                       ) AS snippet,
                       ts_rank(tsv, plainto_tsquery('simple', ?) || plainto_tsquery('german', ?)) AS rank
                $filterSql
                ORDER BY rank DESC, article_number, version_id, document_id
                LIMIT ?
                OFFSET ?
                """.trimIndent(),
                { rs, _ ->
                    SearchHit(
                        articleId = rs.getObject("document_id", UUID::class.java),
                        versionId = rs.getObject("version_id", UUID::class.java),
                        countryCode = rs.getString("country_code"),
                        constitutionTitle = rs.getString("constitution_title"),
                        versionLabel = rs.getString("version_label"),
                        effectiveDate = rs.getDate("effective_date")?.toLocalDate(),
                        articleNumber = rs.getString("article_number"),
                        title = rs.getString("title"),
                        snippet = rs.getString("snippet") ?: "",
                        rank = rs.getDouble("rank"),
                        jurisdictionId = rs.getObject("jurisdiction_id", UUID::class.java),
                        jurisdictionName = rs.getString("jurisdiction_name"),
                        historical = rs.getBoolean("historical"),
                    )
                },
                query.text,
                query.text,
                query.text,
                query.text,
                *filterArgs,
                query.limit,
                query.offset,
            )
        return SearchPage(hits = hits, total = total, limit = query.limit, offset = query.offset, indexGeneration = generation)
    }

    /** Aggregates country, version, effective-date, and jurisdiction counts from the current search documents. */
    fun facets(): SearchFacets {
        val countries =
            jdbcTemplate.query(
                """
                SELECT country_code AS code, MAX(country_name) AS country_name, COUNT(*)::int AS count
                FROM search_documents
                WHERE country_code <> ''
                GROUP BY country_code
                ORDER BY country_code
                """.trimIndent(),
            ) { rs, _ ->
                CountryFacet(
                    code = rs.getString("code"),
                    countryName = rs.getString("country_name") ?: "",
                    count = rs.getInt("count"),
                )
            }
        val versions =
            jdbcTemplate.query(
                """
                SELECT version_id, version_label, constitution_title, country_code, jurisdiction_id, COUNT(*)::int AS count
                FROM search_documents
                GROUP BY version_id, version_label, constitution_title, country_code, jurisdiction_id
                ORDER BY country_code, constitution_title, version_label
                """.trimIndent(),
            ) { rs, _ ->
                VersionFacet(
                    id = rs.getObject("version_id", UUID::class.java),
                    label = rs.getString("version_label"),
                    constitutionTitle = rs.getString("constitution_title"),
                    countryCode = rs.getString("country_code"),
                    jurisdictionId = rs.getObject("jurisdiction_id", UUID::class.java),
                    count = rs.getInt("count"),
                )
            }
        val dates =
            jdbcTemplate.query(
                """
                SELECT effective_date, COUNT(*)::int AS count
                FROM search_documents
                WHERE effective_date IS NOT NULL
                GROUP BY effective_date
                ORDER BY effective_date
                """.trimIndent(),
            ) { rs, _ ->
                DateFacet(
                    effectiveDate = rs.getDate("effective_date")?.toLocalDate()
                        ?: error("effective_date was null"),
                    count = rs.getInt("count"),
                )
            }
        val jurisdictions = jdbcTemplate.query(
            "SELECT jurisdiction_id, MAX(jurisdiction_name) AS name, MAX(country_code) AS country_code, BOOL_OR(historical) AS historical, COUNT(*)::int AS count FROM search_documents WHERE jurisdiction_id IS NOT NULL GROUP BY jurisdiction_id ORDER BY name",
        ) { rs, _ -> com.constitutionatlas.search.api.JurisdictionFacet(rs.getObject("jurisdiction_id", UUID::class.java), rs.getString("name"), rs.getBoolean("historical"), rs.getInt("count"), rs.getString("country_code")) }
        return SearchFacets(countries = countries, versions = versions, dates = dates, jurisdictions = jurisdictions)
    }
}
