package com.constitutionatlas.identity.api

import com.constitutionatlas.identity.repo.AnonymousBrowsingSettings
import com.constitutionatlas.identity.service.AnonymousBrowsingService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

@RestController
class AnonymousBrowsingController(private val service: AnonymousBrowsingService) {
    /**
     * Returns the anonymous browsing policy with effective per-IP and global request limits. Both limits
     * allow zero requests while browsing is disabled.
     */
    @GetMapping("/anonymous-browsing")
    fun publicPolicy(): AnonymousBrowsingSettings = service.publicPolicy()

    /**
     * Returns the saved anonymous browsing limits to an administrator, including limits retained while
     * access is disabled.
     */
    @GetMapping("/admin/anonymous-browsing")
    fun read(@RequestHeader(value = "Authorization", required = false) authorization: String?): AnonymousBrowsingSettings =
        service.read(authorization)

    /** Saves the anonymous browsing policy and both rate limits after administrator step-up authentication. */
    @PutMapping("/admin/anonymous-browsing")
    fun update(
        @RequestHeader(value = "Authorization", required = false) authorization: String?,
        @RequestBody request: AnonymousBrowsingSettings,
    ): AnonymousBrowsingSettings = service.update(authorization, request)
}
