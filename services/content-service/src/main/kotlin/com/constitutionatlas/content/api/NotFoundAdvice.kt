package com.constitutionatlas.content.api

import com.constitutionatlas.content.CatalogUnavailableException
import com.constitutionatlas.content.VersionPublishedException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class NotFoundAdvice {
    /** Returns HTTP 409 with the version_published code for an attempted mutation of published content. */
    @ExceptionHandler(VersionPublishedException::class)
    fun versionPublished(): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.CONFLICT).body(
            mapOf(
                "error" to "Cannot mutate a published version",
                "code" to "version_published",
            ),
        )

    /** Returns HTTP 503 when the Catalog lookup required to serve content fails. */
    @ExceptionHandler(CatalogUnavailableException::class)
    fun catalogUnavailable(ex: CatalogUnavailableException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .body(mapOf("error" to (ex.message ?: "Catalog unavailable")))

    /** Returns HTTP 400, preserving paths and validation codes for invalid ordered content. */
    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(ex: IllegalArgumentException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST).body((ex as? com.constitutionatlas.platform.OrderedContentValidationException)?.body() ?: mapOf("error" to (ex.message ?: "Bad request")))
}
