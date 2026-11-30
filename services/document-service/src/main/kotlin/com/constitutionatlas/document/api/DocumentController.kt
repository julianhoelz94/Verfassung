package com.constitutionatlas.document.api

import com.constitutionatlas.document.repo.DocumentRepository
import com.constitutionatlas.document.service.DocumentService
import com.constitutionatlas.platform.NotFoundException
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

@RestController
class DocumentController(
    private val service: DocumentService,
    private val repository: DocumentRepository,
) {
    /** Lists current document revisions matching the optional query for an editorial reader. */
    @GetMapping("/documents")
    fun list(@RequestParam(required = false) q: String?, @RequestHeader(value = "Authorization", required = false) authorization: String?): List<DocumentDto> {
        service.requireReader(authorization)
        return repository.list(q)
    }

    /** Returns the requested or current revision with the metadata the caller may see. */
    @GetMapping("/documents/{id}")
    fun get(@PathVariable id: UUID, @RequestParam(required = false) revision: Int?, @RequestHeader(value = "Authorization", required = false) authorization: String?): DocumentDto =
        service.getVisible(id, revision, authorization)

    /** Lists the document's revision history for an editorial reader. */
    @GetMapping("/documents/{id}/revisions")
    fun revisions(@PathVariable id: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): List<DocumentRevisionDto> {
        service.requireReader(authorization)
        service.get(id)
        return repository.revisions(id)
    }

    /** Lists document lifecycle events after checking editorial access and document existence. */
    @GetMapping("/documents/{id}/events")
    fun events(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): List<DocumentEventDto> {
        service.requireReader(authorization)
        service.get(id)
        return repository.events(id)
    }

    /** Serves the visible revision's primary file inline for images and as a download otherwise. */
    @GetMapping("/documents/{id}/revisions/{revision}/file")
    fun file(@PathVariable id: UUID, @PathVariable revision: Int, @RequestHeader(value = "Authorization", required = false) authorization: String?): ResponseEntity<ByteArray> {
        val metadata = service.getVisible(id, revision, authorization).revision
        val bytes = repository.file(metadata.id) ?: throw NotFoundException("File not found")
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, (if (metadata.contentType?.startsWith("image/") == true) ContentDisposition.inline() else ContentDisposition.attachment()).filename(metadata.fileName ?: "document").build().toString())
            .contentType(MediaType.parseMediaType(metadata.contentType ?: "application/octet-stream"))
            .body(bytes)
    }

    /** Creates a library document from metadata supplied by an editor or administrator. */
    @PostMapping("/documents")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: SaveDocumentRequest,
    ): DocumentDto = service.create(request, service.requireWriter(authorization))

    /** Submits metadata changes against the caller's expected document revision. */
    @PutMapping("/documents/{id}")
    fun revise(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: SaveDocumentRequest,
    ): DocumentDto = service.revise(id, request, service.requireWriter(authorization))

    /** Replaces the primary file using the multipart upload and expected revision. */
    @PostMapping("/documents/{id}/file", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun upload(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestParam expectedRevision: Int,
        @RequestPart file: MultipartFile,
    ): DocumentDto = service.upload(
        id,
        expectedRevision,
        file.originalFilename ?: "document",
        file.contentType ?: "application/octet-stream",
        file.bytes,
        service.requireWriter(authorization),
    )

    /** Archives the document under the authenticated writer's identity. */
    @PostMapping("/documents/{id}/archive")
    fun archive(
        @PathVariable id: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): DocumentDto = service.archive(id, service.requireWriter(authorization))

    /** Returns scoped links, applying publication and revision visibility checks for anonymous callers. */
    @GetMapping("/links/{targetType}/{targetId}")
    fun links(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @RequestParam(required = false) scopeRevisionId: UUID?,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): List<DocumentLinkDto> {
        if (authorization != null) {
            service.requireReader(authorization)
        } else if (!service.targetIsPublic(targetType, targetId, scopeRevisionId)) {
            throw NotFoundException("Links not found")
        }
        return if (authorization == null) service.publicLinks(targetType, targetId, scopeRevisionId) else service.currentLinks(targetType, targetId, scopeRevisionId, authorization)
    }

    /** Returns link history for the exact target scope to an editorial reader. */
    @GetMapping("/links/{targetType}/{targetId}/events")
    fun linkEvents(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @RequestParam(required = false) scopeRevisionId: UUID?,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): List<DocumentLinkEventDto> {
        service.requireReader(authorization)
        return repository.linkEvents(targetType, targetId, scopeRevisionId)
    }

    /** Adds a revision pin after checking write permission for the target type. */
    @PostMapping("/links/{targetType}/{targetId}")
    fun attach(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: LinkRequest,
    ): List<DocumentLinkDto> = service.attach(targetType, targetId, request, service.requireLinkWriter(targetType, authorization), authorization)

    /** Removes a scoped document relationship after checking the target's write permission. */
    @DeleteMapping("/links/{targetType}/{targetId}/{documentId}")
    fun detach(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @PathVariable documentId: UUID,
        @RequestParam(required = false) scopeRevisionId: UUID?,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): List<DocumentLinkDto> = service.detach(targetType, targetId, scopeRevisionId, documentId, service.requireLinkWriter(targetType, authorization), authorization)

    /** Updates material attached to a target under the caller's link-write authority. */
    @PutMapping("/links/{targetType}/{targetId}/{documentId}/material")
    fun reviseMaterial(
        @PathVariable targetType: String,
        @PathVariable targetId: UUID,
        @PathVariable documentId: UUID,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: ReviseMaterialRequest,
    ): List<DocumentLinkDto> = service.reviseMaterial(targetType, targetId, documentId, request, service.requireLinkWriter(targetType, authorization), authorization)
}
