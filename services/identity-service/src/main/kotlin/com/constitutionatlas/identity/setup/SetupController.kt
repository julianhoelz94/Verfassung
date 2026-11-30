package com.constitutionatlas.identity.setup

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

@RestController
class SetupController(private val service: SetupService) {
    /** Returns the public deployment setup status used before sign-in. */
    @GetMapping("/setup/status")
    fun status(): SetupStatus = service.status()

    /** Returns the deployment's effective supported, enabled and default languages. */
    @GetMapping("/site/languages")
    fun languages(): LanguagePolicy = service.languages()

    /** Returns the administrator's setup preferences, configuration ownership and unmet requirements. */
    @GetMapping("/setup")
    fun read(@RequestHeader(value = "Authorization", required = false) authorization: String?): SetupDetails = service.read(authorization)

    /** Accepts revised setup preferences and returns the checklist after validation and persistence. */
    @PutMapping("/setup")
    fun save(@RequestHeader(value = "Authorization", required = false) authorization: String?, @RequestBody request: SetupPreferences): SetupDetails = service.save(authorization, request)

    /** Requests completion after administrator verification and returns the resulting public setup status. */
    @PostMapping("/setup/complete")
    fun complete(@RequestHeader(value = "Authorization", required = false) authorization: String?): SetupStatus = service.complete(authorization)
}
