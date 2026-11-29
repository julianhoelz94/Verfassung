package com.constitutionatlas.ingestion.api

import com.constitutionatlas.ingestion.client.WriteAccess
import com.constitutionatlas.ingestion.service.ImportUploadService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
class ImportUploadController(private val uploads: ImportUploadService, private val access: WriteAccess) {
    /** Authenticates an importer and begins or resumes an upload in that principal's batch. */
    @PostMapping("/import-batches/{batchId}/uploads")
    @ResponseStatus(HttpStatus.CREATED)
    fun begin(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable batchId: UUID, @RequestBody request: BeginUploadRequest): ImportUploadDto =
        uploads.begin(batchId, access.requireImporter(authorization), request)

    /** Authenticates an importer and returns upload progress only to the upload owner. */
    @GetMapping("/import-uploads/{id}")
    fun get(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID): ImportUploadDto =
        uploads.get(id, access.requireImporter(authorization))

    /** Authenticates an importer and cancels the owner's unfinished upload. */
    @DeleteMapping("/import-uploads/{id}")
    fun cancel(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID): ImportUploadDto =
        uploads.cancel(id, access.requireImporter(authorization))

    /** Authenticates an importer and stores a size- and checksum-validated chunk for the owner's upload. */
    @PutMapping("/import-uploads/{id}/chunks/{index}")
    fun putChunk(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID, @PathVariable index: Int, @RequestBody request: UploadChunkRequest): ImportUploadDto =
        uploads.putChunk(id, index, access.requireImporter(authorization), request)

    /** Authenticates an importer and verifies the complete upload before staging its import or migration item. */
    @PostMapping("/import-uploads/{id}/complete")
    fun complete(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID): ImportUploadDto =
        uploads.complete(authorization, id, access.requireImporter(authorization))
}
