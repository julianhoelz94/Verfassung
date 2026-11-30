package com.constitutionatlas.amendment.api

import com.constitutionatlas.amendment.CatalogUnavailableException
import com.constitutionatlas.amendment.ConflictException
import com.constitutionatlas.amendment.ContentUnavailableException
import com.constitutionatlas.amendment.GoneException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class NotFoundAdvice {
    /** Renders HTTP 409 with the amendment conflict message and its optional error code. */
    @ExceptionHandler(ConflictException::class)
    fun conflict(ex: ConflictException): ResponseEntity<Map<String, String>> {
        val body = mutableMapOf("error" to (ex.message ?: "Conflict"))
        ex.code?.let { body["code"] = it }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body)
    }

    /** Renders HTTP 410 with the retirement message and code for a discontinued operation. */
    @ExceptionHandler(GoneException::class)
    fun gone(ex: GoneException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.GONE).body(
            mapOf(
                "error" to (ex.message ?: "Gone"),
                "code" to ex.code,
            ),
        )

    /** Returns HTTP 503 when amendment processing cannot read the content service. */
    @ExceptionHandler(ContentUnavailableException::class)
    fun contentUnavailable(ex: ContentUnavailableException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .body(mapOf("error" to (ex.message ?: "Content unavailable")))

    /** Returns HTTP 503 when amendment processing cannot read the catalog service. */
    @ExceptionHandler(CatalogUnavailableException::class)
    fun catalogUnavailable(ex: CatalogUnavailableException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .body(mapOf("error" to (ex.message ?: "Catalog unavailable")))

    /** Renders invalid amendment input as HTTP 400 with the validation message. */
    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(ex: IllegalArgumentException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST).body(mapOf("error" to (ex.message ?: "Bad request")))
}
