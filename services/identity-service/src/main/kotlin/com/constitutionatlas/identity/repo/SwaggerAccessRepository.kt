package com.constitutionatlas.identity.repo

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class SwaggerAccessRepository(private val jdbc: JdbcTemplate) {
    /** Reads whether public API documentation is enabled. */
    fun enabled(): Boolean = jdbc.queryForObject(
        "SELECT enabled FROM swagger_access_settings WHERE id = TRUE",
        Boolean::class.java,
    )!!

    /** Persists the deployment's public API documentation setting. */
    fun update(enabled: Boolean) {
        jdbc.update("UPDATE swagger_access_settings SET enabled = ?, updated_at = NOW() WHERE id = TRUE", enabled)
    }
}
