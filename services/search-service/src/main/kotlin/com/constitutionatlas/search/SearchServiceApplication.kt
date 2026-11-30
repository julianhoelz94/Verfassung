package com.constitutionatlas.search

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@SpringBootApplication
class SearchServiceApplication

/** Starts the Search Spring application with the supplied command-line arguments. */
fun main(args: Array<String>) {
    runApplication<SearchServiceApplication>(*args)
}

@RestController
@RequestMapping("/internal")
class InternalController {
    /** Returns the Search service identity and application liveness marker. */
    @GetMapping("/ping")
    fun ping(): Map<String, String> = mapOf("service" to "search-service", "status" to "ok")
}
