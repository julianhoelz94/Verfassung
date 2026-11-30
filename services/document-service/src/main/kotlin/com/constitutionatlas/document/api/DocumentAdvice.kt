package com.constitutionatlas.document.api

import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

class DocumentConflictException(message: String, val code: String = "document_conflict") : RuntimeException(message)

@RestControllerAdvice
class DocumentAdvice {
    /** Maps a document conflict to HTTP 409 while preserving its domain error code. */
    @ExceptionHandler(DocumentConflictException::class)
    fun conflict(ex: DocumentConflictException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("error" to (ex.message ?: "Conflict"), "code" to ex.code))

    /** Maps a duplicate database key to the library's name-conflict response. */
    @ExceptionHandler(DuplicateKeyException::class)
    fun duplicate(ex: DuplicateKeyException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("error" to "Name is already in use", "code" to "name_conflict"))

    /** Maps invalid request arguments to HTTP 400 with the validation message. */
    @ExceptionHandler(IllegalArgumentException::class)
    fun invalid(ex: IllegalArgumentException): ResponseEntity<Map<String, String>> =
        ResponseEntity.badRequest().body(mapOf("error" to (ex.message ?: "Invalid request")))
}
