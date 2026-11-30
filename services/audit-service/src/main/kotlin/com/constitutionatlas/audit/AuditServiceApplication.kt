package com.constitutionatlas.audit

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@SpringBootApplication
class AuditServiceApplication

/** Starts the audit service with the supplied Spring Boot arguments. */
fun main(args: Array<String>) {
    runApplication<AuditServiceApplication>(*args)
}

@RestController
@RequestMapping("/internal")
class InternalController {
    /** Returns the audit service identifier and its liveness status. */
    @GetMapping("/ping")
    fun ping(): Map<String, String> = mapOf("service" to "audit-service", "status" to "ok")
}
