package com.constitutionatlas.catalog

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@SpringBootApplication
class CatalogServiceApplication

/** Starts the Catalog Spring application with the supplied command-line arguments. */
fun main(args: Array<String>) {
    runApplication<CatalogServiceApplication>(*args)
}

@RestController
@RequestMapping("/internal")
class InternalController {
    /** Identifies this process as the catalog service for the internal liveness check. */
    @GetMapping("/ping")
    fun ping(): Map<String, String> = mapOf("service" to "catalog-service", "status" to "ok")
}
