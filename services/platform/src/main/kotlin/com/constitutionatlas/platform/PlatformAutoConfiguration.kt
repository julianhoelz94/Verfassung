package com.constitutionatlas.platform

import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import

@AutoConfiguration
@Import(IdentityClientConfig::class)
class PlatformAutoConfiguration {
    /** Installs the filter that propagates a request correlation ID into logs and response headers. */
    @Bean
    fun correlationIdFilter(): CorrelationIdFilter = CorrelationIdFilter()

    /** Registers the shared HTTP handlers for authentication, authorization, and missing resources. */
    @Bean
    fun problemAdvice(): ProblemAdvice = ProblemAdvice()
}
