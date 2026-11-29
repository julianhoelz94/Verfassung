package com.constitutionatlas.ingestion.api

import com.constitutionatlas.ingestion.client.WriteAccess
import com.constitutionatlas.ingestion.service.SetupProposalService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@RestController
class SetupProposalController(private val service: SetupProposalService, private val access: WriteAccess) {
    /** Requires import access and stages a validated proposal for a constitution that does not yet exist. */
    @PostMapping("/import-setup-proposals")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@RequestHeader(value = "Authorization", required = false) authorization: String?, @RequestBody request: SetupProposalRequest): SetupProposalDto {
        val actor = access.requireImporter(authorization)
        return service.create(authorization, actor.id, request)
    }

    /** Requires import access and reads a proposal owned by the caller or accessible to an administrator. */
    @GetMapping("/import-setup-proposals/{id}")
    fun get(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID): SetupProposalDto {
        val actor = access.requireImporter(authorization)
        return service.get(id, actor.id, "admin" in actor.roles)
    }

    /** Requires import access and an If-Match revision before replacing the caller's accessible setup proposal. */
    @PutMapping("/import-setup-proposals/{id}")
    fun revise(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID, @RequestBody request: SetupProposalRequest, @RequestHeader(value = "If-Match", required = false) revision: String?): SetupProposalDto {
        val actor = access.requireImporter(authorization)
        return service.revise(authorization, id, actor.id, "admin" in actor.roles, request, expected(revision))
    }

    /** Requires editor/admin access and an If-Match revision before updating retained display preferences. */
    @PostMapping("/import-setup-proposals/{id}/display")
    fun display(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID, @RequestBody request: SetupDisplayRequest, @RequestHeader(value = "If-Match", required = false) revision: String?): SetupProposalDto {
        val actor = access.requireEditor(authorization)
        return service.display(id, actor.id, "admin" in actor.roles, request, expected(revision))
    }

    /** Requires editor/admin access and an If-Match revision before recording setup feedback. */
    @PostMapping("/import-setup-proposals/{id}/request-changes")
    fun requestChanges(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID, @RequestBody request: SetupFeedbackRequest, @RequestHeader(value = "If-Match", required = false) revision: String?): SetupProposalDto {
        val actor = access.requireEditor(authorization)
        return service.requestChanges(id, actor.id, "admin" in actor.roles, request.message, expected(revision))
    }

    /**
     * Requires editor/admin access and the reviewed revision before starting recoverable constitution
     * creation.
     */
    @PostMapping("/import-setup-proposals/{id}/confirm")
    fun confirm(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID, @RequestHeader(value = "If-Match", required = false) revision: String?): SetupProposalDto {
        val actor = access.requireEditor(authorization)
        return service.confirm(authorization, id, actor.id, "admin" in actor.roles, expected(revision))
    }

    /** Requires import access and the current revision before withdrawing an accessible proposal. */
    @PostMapping("/import-setup-proposals/{id}/withdraw")
    fun withdraw(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID, @RequestHeader(value = "If-Match", required = false) revision: String?): SetupProposalDto {
        val actor = access.requireImporter(authorization)
        return service.withdraw(id, actor.id, "admin" in actor.roles, expected(revision))
    }

    /** Parses a positive, optionally quoted If-Match revision or raises HTTP 428 when it is absent or invalid. */
    private fun expected(value: String?): Long = value?.removeSurrounding("\"")?.toLongOrNull()?.takeIf { it > 0 }
        ?: throw ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED, "Read the proposal and supply its revision in If-Match")
}
