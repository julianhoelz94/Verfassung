package com.constitutionatlas.ingestion.client

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class ClientConfig {
    /** Provides the HTTP Catalog adapter when no CatalogClient bean has been supplied. */
    @Bean
    @ConditionalOnMissingBean(CatalogClient::class)
    fun catalogClient(@Value("\${catalog.api.url}") catalogUrl: String): CatalogClient =
        RestCatalogClient(catalogUrl)

    /** Provides the HTTP Content adapter when no ContentClient bean has been supplied. */
    @Bean
    @ConditionalOnMissingBean(ContentClient::class)
    fun contentClient(@Value("\${content.api.url}") contentUrl: String): ContentClient =
        RestContentClient(contentUrl)
}
