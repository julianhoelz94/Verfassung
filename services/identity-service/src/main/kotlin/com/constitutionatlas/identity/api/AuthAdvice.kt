package com.constitutionatlas.identity.api

import com.constitutionatlas.identity.BadRequestException
import com.constitutionatlas.identity.ConflictException
import com.constitutionatlas.identity.MailDeliveryException
import com.constitutionatlas.identity.StepUpRequiredException
import com.constitutionatlas.identity.TooManyRequestsException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class AuthAdvice {
    /** Maps an outbound mail delivery failure to HTTP 503 with an error message. */
    @ExceptionHandler(MailDeliveryException::class)
    fun mailUnavailable(ex: MailDeliveryException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(mapOf("error" to (ex.message ?: "Mail delivery is unavailable")))

    /** Returns HTTP 429 when an identity operation exceeds its rate limit. */
    @ExceptionHandler(TooManyRequestsException::class)
    fun tooManyRequests(ex: TooManyRequestsException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(mapOf("error" to (ex.message ?: "Invalid credentials")))

    /** Returns HTTP 403 with the code `step_up_required` so clients can prompt for fresh authentication. */
    @ExceptionHandler(StepUpRequiredException::class)
    fun stepUp(ex: StepUpRequiredException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.FORBIDDEN).body(
            mapOf(
                "error" to (ex.message ?: "Recent step-up authentication required"),
                "code" to "step_up_required",
            ),
        )

    /** Maps a conflict with the account's current state to HTTP 409. */
    @ExceptionHandler(ConflictException::class)
    fun conflict(ex: ConflictException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("error" to (ex.message ?: "Conflict")))

    /** Maps invalid identity input to HTTP 400 with the service's error message. */
    @ExceptionHandler(BadRequestException::class)
    fun badRequest(ex: BadRequestException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST).body(mapOf("error" to (ex.message ?: "Bad request")))
}
