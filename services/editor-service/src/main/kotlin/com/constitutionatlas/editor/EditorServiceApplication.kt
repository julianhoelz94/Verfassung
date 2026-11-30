package com.constitutionatlas.editor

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
class EditorServiceApplication

/** Starts the editor API and its scheduled outbox publishers. */
fun main(args: Array<String>) {
    runApplication<EditorServiceApplication>(*args)
}

@RestController
@RequestMapping("/internal")
class InternalController {
    /** Returns the editor service identity and its liveness status. */
    @GetMapping("/ping")
    fun ping(): Map<String, String> = mapOf("service" to "editor-service", "status" to "ok")
}
