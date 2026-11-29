package com.constitutionatlas.catalog.api

import com.constitutionatlas.catalog.ConflictException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class NotFoundAdvice {
    /** Renders HTTP 409 with the conflict message and its optional machine-readable code. */
    @ExceptionHandler(ConflictException::class)
    fun conflict(ex: ConflictException): ResponseEntity<Map<String, String>> {
        val body = mutableMapOf("error" to (ex.message ?: "Conflict"))
        ex.code?.let { body["code"] = it }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body)
    }

    /** Renders HTTP 400 with structured ordered-content errors when the exception carries them. */
    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(ex: IllegalArgumentException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST).body((ex as? com.constitutionatlas.platform.OrderedContentValidationException)?.body() ?: mapOf("error" to (ex.message ?: "Bad request")))
}
