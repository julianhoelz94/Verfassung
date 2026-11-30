package com.constitutionatlas.identity.service

import com.constitutionatlas.identity.config.IdentitySeedProperties
import com.constitutionatlas.identity.crypto.Tokens
import com.constitutionatlas.identity.crypto.encodeRequired
import com.constitutionatlas.identity.repo.IdentityRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Component
@Order(1)
class IdentitySeedRunner(
    private val properties: IdentitySeedProperties,
    private val identityRepository: IdentityRepository,
    private val passwordEncoder: PasswordEncoder,
    private val mfaService: MfaService,
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * Creates development accounts and scoped automation credentials according to the configured seed mode.
     * Reset mode also resets existing fixture passwords.
     */
    override fun run(args: ApplicationArguments) {
        val mode = properties.mode.trim().lowercase()
        if (mode == "off" || mode.isBlank()) {
            log.info("Identity seed mode is off")
            return
        }
        if (mode != "create-only" && mode != "reset") {
            throw IllegalStateException("identity.seed.mode must be off, create-only, or reset")
        }
        upsert(properties.editorEmail, properties.editorPassword, listOf("editor", "reviewer", "publisher"), mode)
        upsert(properties.reviewerEmail, properties.reviewerPassword, listOf("reviewer"), mode)
        upsert(properties.publisherEmail, properties.publisherPassword, listOf("publisher"), mode)
        upsert(properties.adminEmail, properties.adminPassword, listOf("admin"), mode)
        upsert(properties.viewerEmail, properties.viewerPassword, listOf("viewer"), mode)
        seedServiceToken()
        seedIngestionPublishToken()
        seedNarrowToken("local-ingestion-audit", properties.ingestionAuditToken, listOf("audit:append"))
        seedNarrowToken("local-ingestion-search", properties.ingestionSearchToken, listOf("search:reindex"))
    }

    /**
     * Creates or refreshes the configured automation token with the seed scope list, reserving ingestion
     * publication for its separate credential.
     */
    private fun seedServiceToken() {
        val plaintext = properties.serviceToken.trim()
        if (plaintext.isEmpty()) {
            return
        }
        val hash = Tokens.sha256Hex(plaintext)
        if (identityRepository.findValidServiceTokenByHash(hash) != null) {
            identityRepository.replaceActiveServiceTokenScopes(SEED_TOKEN_NAME, ServiceTokenService.ALLOWED_SCOPES.filterNot { it == "ingestion:publish" })
            identityRepository.renewActiveServiceTokenExpiry(SEED_TOKEN_NAME, seedTokenExpiry())
            return
        }
        if (identityRepository.findActiveServiceTokenByName(SEED_TOKEN_NAME) != null) {
            identityRepository.replaceActiveServiceTokenScopes(SEED_TOKEN_NAME, ServiceTokenService.ALLOWED_SCOPES.filterNot { it == "ingestion:publish" })
            identityRepository.renewActiveServiceTokenExpiry(SEED_TOKEN_NAME, seedTokenExpiry())
            return
        }
        val createdBy =
            identityRepository.findUserByEmail(properties.adminEmail)
                ?: identityRepository.listUsers().firstOrNull()
                ?: return
        identityRepository.insertServiceToken(
            SEED_TOKEN_NAME,
            hash,
            ServiceTokenService.ALLOWED_SCOPES.filterNot { it == "ingestion:publish" },
            createdBy.id,
            seedTokenExpiry(),
        )
        log.info("Seeded automation service token '{}'", SEED_TOKEN_NAME)
    }

    /** Seeds the dedicated ingestion publisher credential with only the ingestion publication scope. */
    private fun seedIngestionPublishToken() {
        seedNarrowToken("local-ingestion-publisher", properties.ingestionPublishToken, listOf("ingestion:publish"))
    }

    /** Creates or refreshes a named fixture token to match its configured secret, expiry and restricted scopes. */
    private fun seedNarrowToken(name: String, supplied: String, scopes: List<String>) {
        val plaintext = supplied.trim()
        if (plaintext.isEmpty()) return
        val existing = identityRepository.findActiveServiceTokenByName(name)
        if (existing != null) {
            identityRepository.replaceActiveServiceTokenScopes(name, scopes)
            identityRepository.renewActiveServiceTokenExpiry(name, seedTokenExpiry())
            if (existing.tokenHash != Tokens.sha256Hex(plaintext)) {
                identityRepository.rotateServiceToken(existing.id, Tokens.sha256Hex(plaintext), seedTokenExpiry())
            }
            return
        }
        val createdBy = identityRepository.findUserByEmail(properties.adminEmail) ?: return
        identityRepository.insertServiceToken(name, Tokens.sha256Hex(plaintext), scopes, createdBy.id, seedTokenExpiry())
        log.info("Seeded narrow ingestion service token '{}'; plaintext is not logged", name)
    }

    /**
     * Creates a configured fixture account or updates it according to the seed mode, then applies its assigned
     * roles.
     */
    private fun upsert(email: String, password: String, roleNames: List<String>, mode: String) {
        if (email.isBlank() || password.isBlank()) {
            return
        }
        val existing = identityRepository.findUserByEmail(email)
        val userId =
            if (existing == null) {
                identityRepository.insertUser(email, passwordEncoder.encodeRequired(password))
            } else if (mode == "reset") {
                identityRepository.updatePasswordHash(existing.id, passwordEncoder.encodeRequired(password))
                existing.id
            } else {
                existing.id
            }
        roleNames.forEach { roleName ->
            val roleId = identityRepository.findRoleId(roleName) ?: return@forEach
            identityRepository.assignRole(userId, roleId)
        }
        if (
            properties.totpSecret.isNotBlank() &&
            roleNames.any { it == "admin" || it == "publisher" }
        ) {
            mfaService.ensureSeedTotp(userId, properties.totpSecret)
        }
    }

    /** Returns the UTC expiration at the maximum allowed service-token lifetime. */
    private fun seedTokenExpiry(): OffsetDateTime =
        OffsetDateTime.now(ZoneOffset.UTC).plusDays(ServiceTokenService.MAX_TTL_DAYS)

    companion object {
        const val SEED_TOKEN_NAME = "seeded-automation"
    }
}
