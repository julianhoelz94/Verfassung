package com.constitutionatlas.amendment

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@SpringBootApplication
class AmendmentServiceApplication

/** Starts the Spring Boot amendment service with the supplied launch arguments. */
fun main(args: Array<String>) {
    runApplication<AmendmentServiceApplication>(*args)
}

@RestController
@RequestMapping("/internal")
class InternalController {
    /** Identifies the running amendment service for internal health probes. */
    @GetMapping("/ping")
    fun ping(): Map<String, String> = mapOf("service" to "amendment-service", "status" to "ok")
}
