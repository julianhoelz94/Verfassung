package com.constitutionatlas.content.api

import com.constitutionatlas.content.client.ContentReadAccess
import com.constitutionatlas.content.client.WriteAccess
import com.constitutionatlas.content.service.OrderedContentService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
class OrderedContentController(private val content: OrderedContentService, private val access: WriteAccess, private val readAccess: ContentReadAccess) {
    /**
     * Seals the approved snapshot for its reserved publication attempt after checking the ingestion
     * publisher scope.
     */
    @PostMapping("/versions/{versionId}/seal-import")
    fun sealImport(@PathVariable versionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?, @RequestBody request: SealImportSnapshot): OrderedSnapshot {
        access.requireImportPublisher(authorization)
        return content.sealImport(versionId, request.attemptId, request.expectedGeneration, request.settingsRevisionId)
    }

    /** Returns the ordered snapshot after checking version visibility. */
    @GetMapping("/versions/{versionId}/content")
    fun get(@PathVariable versionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): OrderedSnapshot {
        readAccess.requireVisible(versionId, authorization)
        return content.get(versionId)
    }

    /** Requires content write access and submits the ordered snapshot against the caller's generation. */
    @PutMapping("/versions/{versionId}/content")
    fun save(@PathVariable versionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?, @RequestBody request: OrderedSnapshotWrite): OrderedSnapshot {
        access.requireContentWriter(authorization)
        return content.save(versionId, request)
    }

    /** Returns a visible snapshot in the importable ordered-content format. */
    @GetMapping("/versions/{versionId}/export")
    fun export(@PathVariable versionId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): OrderedContentExport {
        readAccess.requireVisible(versionId, authorization)
        return content.export(versionId)
    }

    /** Returns the visible snapshot validated against a particular publication attempt. */
    @GetMapping("/versions/{versionId}/publish-receipt")
    fun receipt(@PathVariable versionId: UUID, @RequestParam attemptId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): OrderedSnapshot {
        readAccess.requireVisible(versionId, authorization)
        return content.publishReceipt(versionId, attemptId)
    }

    /** Finds a node or text entry by logical identity in the requested visible version. */
    @GetMapping("/versions/{versionId}/resolve")
    fun resolve(@PathVariable versionId: UUID, @RequestParam logicalId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): ResolvedContent {
        readAccess.requireVisible(versionId, authorization)
        return content.resolve(versionId, logicalId)
    }
}

data class SealImportSnapshot(val attemptId: UUID, val expectedGeneration: Long, val settingsRevisionId: UUID) : com.constitutionatlas.platform.StrictOrderedWrite()
