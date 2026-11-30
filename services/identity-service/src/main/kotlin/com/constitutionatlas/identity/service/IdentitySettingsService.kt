package com.constitutionatlas.identity.service

import com.constitutionatlas.identity.BadRequestException
import com.constitutionatlas.identity.api.IdentitySettingsDto
import com.constitutionatlas.identity.api.UpdateIdentitySettingsRequest
import com.constitutionatlas.identity.config.IdentityMfaProperties
import com.constitutionatlas.identity.crypto.SecretBox
import com.constitutionatlas.identity.mail.OutboundMailer
import com.constitutionatlas.identity.repo.IdentitySettingsRepository
import com.constitutionatlas.identity.repo.StoredIdentitySettings
import org.springframework.core.env.Environment
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.net.URI

@Service
class IdentitySettingsService(
    private val repository: IdentitySettingsRepository,
    private val setupRepository: com.constitutionatlas.identity.setup.SetupRepository,
    private val authService: AuthService,
    private val environment: Environment,
    mfaProperties: IdentityMfaProperties,
    private val environmentSettings: com.constitutionatlas.identity.setup.SettingsEnvironment,
) {
    private val box = SecretBox(mfaProperties.encryptionKey)

    /**
     * Allows self-registration only when enabled by effective policy and outgoing mail is configured, validated
     * and active.
     */
    fun registrationEnabled(): Boolean =
        environmentSettings.effective(repository.get()).selfRegistrationEnabled &&
            !setupRepository.get().mailDeferred &&
            currentMail().configured() &&
            runCatching { validateConfiguration() }.isSuccess

    /** Exposes the effective registration switch to the public sign-up form. */
    fun publicRegistrationStatus(): Map<String, Boolean> = mapOf("enabled" to registrationEnabled())

    /**
     * Builds the mailer's effective SMTP configuration, decrypting its password and honoring setup mail
     * deferral.
     */
    fun currentMail(): com.constitutionatlas.identity.config.IdentityMailProperties {
        val current = environmentSettings.effective(repository.get())
        return com.constitutionatlas.identity.config.IdentityMailProperties(
            enabled = current.mailEnabled && !setupRepository.get().mailDeferred,
            from = current.mailFrom,
            fromName = current.mailFromName,
            publicBaseUrl = current.mailPublicBaseUrl,
            host = current.smtpHost,
            port = current.smtpPort,
            username = current.smtpUsername,
            password = current.smtpPasswordCipher?.let(box::decrypt) ?: "",
            auth = current.smtpAuth,
            startTls = current.smtpStarttls,
            ssl = current.smtpSsl,
        )
    }

    /**
     * Returns the effective registration and mail settings to an administrator, including the password-presence
     * flag.
     */
    fun read(authorization: String?): IdentitySettingsDto {
        requireAdmin(authorization)
        return dto(environmentSettings.effective(repository.get()))
    }

    /**
     * Validates and saves writable settings after an administrator confirms a second factor. A blank password
     * preserves the current secret unless explicitly cleared. Enabling mail also ends setup deferral.
     */
    @Transactional
    fun update(authorization: String?, incoming: UpdateIdentitySettingsRequest): IdentitySettingsDto {
        val request = environmentSettings.request(incoming)
        requireAdmin(authorization)
        authService.requireFreshStepUp(authorization)
        val old = environmentSettings.effective(repository.get())
        val (host, from, base) = validate(request)
        val cipher = when {
            request.clearSmtpPassword -> null
            !request.smtpPassword.isNullOrBlank() -> box.encrypt(request.smtpPassword)
            else -> old.smtpPasswordCipher
        }
        if (request.mailEnabled && request.smtpAuth && (request.smtpUsername.isBlank() || cipher == null)) {
            throw BadRequestException("SMTP authentication requires a username and password")
        }
        val updated = StoredIdentitySettings(
            request.selfRegistrationEnabled,
            request.mailEnabled,
            from,
            request.mailFromName.trim(),
            base,
            host,
            request.smtpPort,
            request.smtpUsername.trim(),
            cipher,
            request.smtpAuth,
            request.smtpStarttls,
            request.smtpSsl,
        )
        repository.update(environmentSettings.writable(updated, repository.get()))
        if (updated.mailEnabled) {
            val state = setupRepository.get()
            setupRepository.preferences(false, state.accessReviewed)
        }
        return dto(environmentSettings.effective(repository.get()))
    }

    /**
     * Checks the effective mail and registration settings, including the credentials required by SMTP
     * authentication.
     */
    fun validateConfiguration() {
        val value = environmentSettings.effective(repository.get())
        validate(UpdateIdentitySettingsRequest(value.selfRegistrationEnabled, value.mailEnabled, value.mailFrom, value.mailFromName, value.mailPublicBaseUrl, value.smtpHost, value.smtpPort, value.smtpUsername, smtpAuth = value.smtpAuth, smtpStarttls = value.smtpStarttls, smtpSsl = value.smtpSsl))
        if (value.mailEnabled && value.smtpAuth && (value.smtpUsername.isBlank() || value.smtpPasswordCipher == null)) throw BadRequestException("SMTP authentication requires a username and password")
    }

    /**
     * Returns the normalized SMTP host, sender address and public base URL after checking the requested mail and
     * registration policy.
     */
    private fun validate(request: UpdateIdentitySettingsRequest): Triple<String, String, String> {
        val host = request.smtpHost.trim()
        val from = request.mailFrom.trim()
        val base = request.mailPublicBaseUrl.trim().trimEnd('/')
        if (!request.mailEnabled && !request.selfRegistrationEnabled) return Triple(host, from, base)
        if (request.smtpPort !in 1..65535 || host.length > 255 || from.length > 254 || !from.matches(Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))) {
            throw BadRequestException("Invalid mail settings")
        }
        validateMailEndpoint(host, base)
        if (request.smtpSsl && request.smtpStarttls) throw BadRequestException("Choose one SMTP TLS mode")
        if (!request.smtpSsl && !request.smtpStarttls && !environment.activeProfiles.contains("ci")) {
            throw BadRequestException("SMTP TLS is required")
        }
        if (request.selfRegistrationEnabled && !request.mailEnabled) {
            throw BadRequestException("Configure and enable mail before opening registration")
        }
        return Triple(host, from, base)
    }

    /** Requires an SMTP hostname and a bare HTTPS origin, allowing HTTP for localhost or 127.0.0.1. */
    private fun validateMailEndpoint(host: String, base: String) {
        val uri = runCatching { URI(base) }.getOrNull()
        if (host.isBlank() ||
            !host.matches(Regex("^[A-Za-z0-9.-]+$")) ||
            uri?.scheme !in setOf("https", "http") ||
            uri?.host.isNullOrBlank() ||
            (uri?.scheme == "http" && uri.host !in setOf("localhost", "127.0.0.1")) ||
            uri?.rawUserInfo != null ||
            uri?.rawQuery != null ||
            uri?.rawFragment != null ||
            (uri?.rawPath?.isNotEmpty() == true)
        ) {
            throw BadRequestException("A valid HTTPS public URL and SMTP host are required")
        }
    }

    /**
     * Sends a test message to the validated recipient after fresh administrator authentication. Each attempt
     * counts against the administrator's mail-test limit.
     */
    fun testMail(authorization: String?, to: String, mailer: OutboundMailer) {
        val admin = requireAdmin(authorization)
        authService.requireFreshStepUp(authorization)
        val address = to.trim()
        if (address.length > 254 || !address.matches(Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))) {
            throw BadRequestException("A valid recipient address is required")
        }
        val throttleKey = "test-mail:${admin.id}"
        authService.rejectLocked(throttleKey)
        authService.recordLockedFailure(throttleKey)
        mailer.sendTest(address)
    }

    /** Requires an administrator session before reading or changing identity settings. */
    private fun requireAdmin(authorization: String?) = authService.requireAdminSession(authorization)

    /** Projects effective settings into the admin response, exposing only whether an SMTP password is stored. */
    private fun dto(current: StoredIdentitySettings) = IdentitySettingsDto(
        selfRegistrationEnabled = current.selfRegistrationEnabled,
        mailEnabled = current.mailEnabled,
        mailFrom = current.mailFrom,
        mailFromName = current.mailFromName,
        mailPublicBaseUrl = current.mailPublicBaseUrl,
        smtpHost = current.smtpHost,
        smtpPort = current.smtpPort,
        smtpUsername = current.smtpUsername,
        smtpPasswordSet = current.smtpPasswordCipher != null,
        smtpAuth = current.smtpAuth,
        smtpStarttls = current.smtpStarttls,
        smtpSsl = current.smtpSsl,
    )
}
