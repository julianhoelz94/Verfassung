package com.constitutionatlas.search.client

import java.time.LocalDate
import java.util.UUID

data class IndexableArticle(
    val articleId: UUID,
    val versionId: UUID,
    val countryCode: String,
    val countryName: String,
    val constitutionTitle: String,
    val versionLabel: String,
    val effectiveDate: LocalDate?,
    val articleNumber: String,
    val title: String,
    val body: String,
    val languageCode: String = "en",
    val jurisdictionId: UUID? = null,
    val jurisdictionName: String? = null,
    val historical: Boolean = false,
)

fun interface IndexSource {
    /** Returns the complete published article inventory used to replace the search index. */
    fun loadPublishedArticles(): List<IndexableArticle>
}
