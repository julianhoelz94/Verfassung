package com.constitutionatlas.identity.api

import com.constitutionatlas.identity.service.ContentTranslationService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

@RestController
class ContentTranslationController(private val service: ContentTranslationService) {
    /** Reports whether the site has enabled a translation provider. */
    @GetMapping("/content-translation/availability")
    fun availability(): Map<String, Boolean> = service.availability()

    /** Returns the site-wide provider settings and shared-key status to an administrator. */
    @GetMapping("/content-translation/admin")
    fun site(@RequestHeader(value = "Authorization", required = false) authorization: String?): ContentTranslationSiteDto =
        service.site(authorization)

    /** Updates the translation provider and shared credential after administrator step-up authentication. */
    @PutMapping("/content-translation/admin")
    fun updateSite(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: UpdateContentTranslationSiteRequest,
    ): ContentTranslationSiteDto = service.updateSite(authorization, request)

    /**
     * Returns the caller's automatic translation preference and whether a personal Google key is
     * configured.
     */
    @GetMapping("/content-translation/me")
    fun user(@RequestHeader(value = "Authorization", required = false) authorization: String?): ContentTranslationUserDto =
        service.user(authorization)

    /**
     * Updates the caller's automatic translation preference and optionally replaces or clears the
     * personal Google key.
     */
    @PutMapping("/content-translation/me")
    fun updateUser(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: UpdateContentTranslationUserRequest,
    ): ContentTranslationUserDto = service.updateUser(authorization, request)

    /** Translates a passage into the requested language and identifies the provider used. */
    @PostMapping("/content-translation/translate")
    fun translate(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: TranslateContentRequest,
    ): TranslateContentResponse = service.translate(authorization, request)

    /**
     * Translates a batch and returns the results in input order, including repeated passages. The
     * response also identifies the provider used for the batch.
     */
    @PostMapping("/content-translation/translate-batch")
    fun translateBatch(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: TranslateContentBatchRequest,
    ): TranslateContentBatchResponse = service.translateBatch(authorization, request)
}
