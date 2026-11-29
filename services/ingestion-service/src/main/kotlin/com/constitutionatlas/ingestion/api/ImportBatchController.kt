package com.constitutionatlas.ingestion.api

import com.constitutionatlas.ingestion.client.WriteAccess
import com.constitutionatlas.ingestion.service.ImportService
import com.constitutionatlas.ingestion.service.ImportValidator
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
class ImportBatchController(private val imports: ImportService, private val access: WriteAccess) {
    /** Requires import access and creates a batch owned by the authenticated principal. */
    @PostMapping("/import-batches")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@RequestHeader(value = "Authorization", required = false) authorization: String?): ImportBatchDto =
        imports.createBatch(access.requireImporter(authorization).id)

    /** Requires import access and returns the requested batch only to its owner. */
    @GetMapping("/import-batches/{id}")
    fun get(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID): ImportBatchDto =
        imports.getBatch(id, access.requireImporter(authorization).id)

    /**
     * Requires import access and confirmed settings pins for scoped uploads before staging an idempotent batch
     * item.
     */
    @PostMapping("/import-batches/{id}/items")
    @ResponseStatus(HttpStatus.CREATED)
    fun stage(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable id: UUID,
        @RequestBody request: StageBatchItemRequest,
    ): ImportJobDto {
        val actor = access.requireImporter(authorization)
        ImportValidator.requireConfirmedPinForScopedUpload(actor, request.payload)
        return imports.stageBatchItem(authorization, id, actor.id, request)
    }
}
