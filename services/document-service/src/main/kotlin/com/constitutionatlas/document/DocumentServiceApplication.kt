package com.constitutionatlas.document

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@SpringBootApplication
class DocumentServiceApplication

/** Starts the document service with the supplied Spring Boot arguments. */
fun main(args: Array<String>) {
    runApplication<DocumentServiceApplication>(*args)
}

@RestController
@RequestMapping("/internal")
class InternalController {
    /** Returns the service identity and status for the internal ping endpoint. */
    @GetMapping("/ping")
    fun ping(): Map<String, String> = mapOf("service" to "document-service", "status" to "ok")
}
