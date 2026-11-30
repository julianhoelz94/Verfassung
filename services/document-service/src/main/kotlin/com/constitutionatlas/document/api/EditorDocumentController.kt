package com.constitutionatlas.document.api

import com.constitutionatlas.document.service.CreateLinkedDocumentRequest
import com.constitutionatlas.document.service.DocumentService
import com.constitutionatlas.document.service.EditorDocumentService
import com.constitutionatlas.document.service.ReplaceDocumentFileRequest
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

@RestController
class EditorDocumentController(private val service: EditorDocumentService, private val documents: DocumentService) {
    /** Creates a reusable library document with its optional file before it is attached to a target. */
    @PostMapping("/library/documents", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    fun stage(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestPart metadata: CreateLinkedDocumentRequest,
        @RequestPart(required = false) file: MultipartFile?,
    ): DocumentDto = service.create("library", UUID(0, 0), metadata, file?.originalFilename, file?.contentType, file?.bytes, documents.requireWriter(authorization), authorization)

    /** Accepts an idempotent primary-file replacement from an authorized library writer. */
    @PostMapping("/library/documents/{id}/file", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun replaceFile(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestPart metadata: ReplaceDocumentFileRequest,
        @RequestPart file: MultipartFile,
    ): DocumentDto = service.replaceFile(id, metadata, file.originalFilename ?: "document", file.contentType ?: "application/octet-stream", file.bytes, documents.requireWriter(authorization))

    /** Creates the document and pins it to the specified target using the caller's link permission. */
    @PostMapping("/links/{targetType}/{targetId}/documents", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestPart metadata: CreateLinkedDocumentRequest,
        @RequestPart(required = false) file: MultipartFile?,
    ): DocumentDto {
        val actor = documents.requireLinkWriter(targetType, authorization)
        return service.create(targetType, targetId, metadata, file?.originalFilename, file?.contentType, file?.bytes, actor, authorization)
    }
}
