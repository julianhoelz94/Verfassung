package com.constitutionatlas.ingestion

import com.constitutionatlas.platform.JsonReadLimits
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.context.annotation.Import
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@SpringBootApplication
@Import(JsonReadLimits::class)
@EnableScheduling
class IngestionServiceApplication

/** Starts the Ingestion Spring application, including scheduled reconciliation and delivery tasks. */
fun main(args: Array<String>) {
    runApplication<IngestionServiceApplication>(*args)
}

@RestController
@RequestMapping("/internal")
class InternalController {
    /** Returns the Ingestion service identity and application liveness marker. */
    @GetMapping("/ping")
    fun ping(): Map<String, String> = mapOf("service" to "ingestion-service", "status" to "ok")
}
