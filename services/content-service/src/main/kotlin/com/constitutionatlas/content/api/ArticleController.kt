package com.constitutionatlas.content.api

import com.constitutionatlas.content.client.ContentReadAccess
import com.constitutionatlas.content.client.WriteAccess
import com.constitutionatlas.content.service.ArticleQueryService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
class ArticleController(
    private val articleQueryService: ArticleQueryService,
    private val writeAccess: WriteAccess,
    private val readAccess: ContentReadAccess,
) {
    /** Lists articles from a visible version with optional bodies and a total count for pagination. */
    @GetMapping("/versions/{versionId}/articles")
    fun listArticles(
        @PathVariable versionId: UUID,
        @RequestParam(required = false) offset: Int?,
        @RequestParam(required = false) limit: Int?,
        @RequestParam(required = false, defaultValue = "false") includeBody: Boolean,
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
    ): ResponseEntity<List<ArticleSummary>> {
        readAccess.requireVisible(versionId, authorization)
        val off = (offset ?: 0).coerceAtLeast(0)
        val lim = (limit ?: 200).coerceIn(1, 200)
        val items = articleQueryService.listByVersion(versionId, off, lim, includeBody)
        val total = articleQueryService.countByVersion(versionId)
        return ResponseEntity.ok().header("X-Total-Count", total.toString()).body(items)
    }

    /** Lists ordered root units from a visible snapshot and includes the total root count in the response header. */
    @GetMapping("/versions/{versionId}/units")
    fun listUnits(@PathVariable versionId: UUID, @RequestParam(required = false) offset: Int?, @RequestParam(required = false) limit: Int?, @RequestParam(defaultValue = "false") includeBody: Boolean, @RequestHeader(value = "Authorization", required = false) authorization: String?): ResponseEntity<List<ArticleSummary>> {
        readAccess.requireVisible(versionId, authorization)
        val (items, total) = articleQueryService.listUnits(versionId, (offset ?: 0).coerceAtLeast(0), (limit ?: 200).coerceIn(1, 200), includeBody)
        return ResponseEntity.ok().header("X-Total-Count", total.toString()).body(items)
    }

    /** Replaces a writable version's legacy article trees after authenticating the content writer. */
    @PutMapping("/versions/{versionId}/articles")
    fun replaceArticles(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable versionId: UUID,
        @RequestBody articles: List<ArticleWrite>,
    ): List<ArticleSummary> {
        writeAccess.requireContentWriter(authorization)
        return articleQueryService.replaceForVersion(versionId, articles)
    }

    /** Returns the requested article and its children after checking its version's visibility. */
    @GetMapping("/articles/{articleId}")
    fun getArticle(@PathVariable articleId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): ArticleDetail {
        val article = articleQueryService.getById(articleId)
        readAccess.requireVisible(article.versionId, authorization)
        return article
    }

    /** Reads a root occurrence within the requested visible version. */
    @GetMapping("/versions/{versionId}/units/{unitId}")
    fun getUnit(@PathVariable versionId: UUID, @PathVariable unitId: UUID, @RequestHeader(value = "Authorization", required = false) authorization: String?): ArticleDetail {
        readAccess.requireVisible(versionId, authorization)
        return articleQueryService.getUnit(versionId, unitId)
    }

    /** Updates a legacy article's title and body as an authenticated content writer. */
    @PatchMapping("/articles/{articleId}")
    fun patchArticle(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable articleId: UUID,
        @RequestBody patch: ArticlePatch,
    ): ArticleDetail {
        writeAccess.requireContentWriter(authorization)
        return articleQueryService.updateText(articleId, patch.title, patch.body)
    }

    /** Updates the title of a legacy node and returns the revised node. */
    @PatchMapping("/nodes/{nodeId}")
    fun patchNode(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable nodeId: UUID,
        @RequestBody patch: NodePatch,
    ): ContentNodeDto {
        writeAccess.requireContentWriter(authorization)
        return articleQueryService.updateNodeTitle(nodeId, patch.title)
    }

    /** Absorbs unselected legacy node kinds and returns the number processed. */
    @PostMapping("/versions/{versionId}/restructure")
    fun restructure(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @PathVariable versionId: UUID,
        @RequestBody request: RestructureRequest,
    ): Map<String, Int> {
        writeAccess.requireContentWriter(authorization)
        val absorbed = articleQueryService.restructure(versionId, request.keepKinds)
        return mapOf("absorbed" to absorbed)
    }
}
