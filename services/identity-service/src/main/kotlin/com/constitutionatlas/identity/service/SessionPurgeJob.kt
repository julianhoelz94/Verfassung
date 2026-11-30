package com.constitutionatlas.identity.service

import com.constitutionatlas.identity.repo.OAuthRepository
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class SessionPurgeJob(private val authService: AuthService, private val oauth: OAuthRepository) {
    /** Periodically removes expired or idle user sessions and stale OAuth records. */
    @Scheduled(fixedDelayString = "PT10M")
    fun purge() {
        authService.purgeExpired()
        oauth.purgeExpired()
    }
}
