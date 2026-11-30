package com.constitutionatlas.editor.api

import com.constitutionatlas.editor.ConflictException
import com.constitutionatlas.editor.DownstreamException
import com.constitutionatlas.editor.StepUpRequiredException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class EditorAdvice {
    /** Returns HTTP 403 with the step_up_required code so the caller can request fresh authentication. */
    @ExceptionHandler(StepUpRequiredException::class)
    fun stepUp(ex: StepUpRequiredException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.FORBIDDEN).body(
            mapOf(
                "error" to (ex.message ?: "Recent step-up authentication required"),
                "code" to "step_up_required",
            ),
        )

    /** Returns HTTP 409 and includes the domain conflict code when one is available. */
    @ExceptionHandler(ConflictException::class)
    fun conflict(ex: ConflictException): ResponseEntity<Map<String, String>> {
        val body = mutableMapOf("error" to (ex.message ?: "Conflict"))
        ex.code?.let { body["code"] = it }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body)
    }

    /** Maps a downstream service failure to HTTP 502. */
    @ExceptionHandler(DownstreamException::class)
    fun downstream(ex: DownstreamException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(mapOf("error" to (ex.message ?: "Downstream failure")))

    /** Returns HTTP 400, preserving ordered-content validation details when present. */
    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(ex: IllegalArgumentException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST).body((ex as? com.constitutionatlas.platform.OrderedContentValidationException)?.body() ?: mapOf("error" to (ex.message ?: "Bad request")))
}
