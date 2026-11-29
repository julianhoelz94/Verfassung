package com.constitutionatlas.ingestion.api

import com.constitutionatlas.ingestion.client.WriteAccess
import com.constitutionatlas.ingestion.service.MigrationService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
class MigrationController(private val migrations: MigrationService, private val access: WriteAccess) {
    /** Authenticates the caller and lists migration runs visible under the service's ownership and staff rules. */
    @GetMapping("/migration-runs")
    fun list(@RequestHeader(value = "Authorization", required = false) authorization: String?) = migrations.list(access.authenticate(authorization))

    /** Requires import access and creates or reuses a run for the submitted source inventory. */
    @PostMapping("/migration-runs")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@RequestHeader(value = "Authorization", required = false) authorization: String?, @RequestBody request: CreateMigrationRun) = migrations.create(access.requireImporter(authorization), request)

    /** Authenticates the caller and loads an accessible migration run with current item outcomes. */
    @GetMapping("/migration-runs/{id}")
    fun get(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID) = migrations.get(id, access.authenticate(authorization))

    /** Requires import access and stages a resource under the run owner's stable source key. */
    @PostMapping("/migration-runs/{id}/items")
    @ResponseStatus(HttpStatus.CREATED)
    fun stage(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID, @RequestBody request: StageMigrationItem) = migrations.stage(id, access.requireImporter(authorization), request, authorization)

    /** Authenticates the caller and returns a bounded preparation-attempt page for an accessible run item. */
    @GetMapping("/migration-runs/{id}/items/{itemId}/attempts")
    fun attempts(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID, @PathVariable itemId: UUID, @RequestParam(defaultValue = "0") offset: Int, @RequestParam(defaultValue = "20") limit: Int) = migrations.attempts(id, itemId, access.authenticate(authorization), offset, limit)

    /** Requires editor/admin access before preparing a resource whose dependencies are resolved. */
    @PostMapping("/migration-runs/{id}/items/{itemId}/prepare")
    fun prepare(@RequestHeader(value = "Authorization", required = false) authorization: String?, @PathVariable id: UUID, @PathVariable itemId: UUID) = migrations.prepare(id, itemId, access.requireEditor(authorization), authorization)
}
