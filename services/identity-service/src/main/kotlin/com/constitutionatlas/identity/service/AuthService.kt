package com.constitutionatlas.identity.service

import com.constitutionatlas.identity.BadRequestException
import com.constitutionatlas.identity.ConflictException
import com.constitutionatlas.identity.StepUpRequiredException
import com.constitutionatlas.identity.TooManyRequestsException
import com.constitutionatlas.identity.api.LoginResponse
import com.constitutionatlas.identity.api.MfaEnrollConfirmDto
import com.constitutionatlas.identity.api.MfaEnrollStartDto
import com.constitutionatlas.identity.api.MfaRecoveryDto
import com.constitutionatlas.identity.api.SessionInfoDto
import com.constitutionatlas.identity.api.UserDto
import com.constitutionatlas.identity.client.AuthAudit
import com.constitutionatlas.identity.config.IdentityLoginProperties
import com.constitutionatlas.identity.config.IdentityMfaProperties
import com.constitutionatlas.identity.config.IdentitySessionProperties
import com.constitutionatlas.identity.crypto.Tokens
import com.constitutionatlas.identity.crypto.Totp
import com.constitutionatlas.identity.crypto.encodeRequired
import com.constitutionatlas.identity.repo.IdentityRepository
import com.constitutionatlas.identity.repo.McpKeyRepository
import com.constitutionatlas.identity.repo.OAuthRepository
import com.constitutionatlas.identity.repo.PasskeyRepository
import com.constitutionatlas.identity.repo.StoredUser
import com.constitutionatlas.identity.repo.toUserDto
import com.constitutionatlas.platform.ForbiddenException
import com.constitutionatlas.platform.UnauthorizedException
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Service
class AuthService(
    private val identityRepository: IdentityRepository,
    private val deploymentConfiguration: com.constitutionatlas.identity.setup.DeploymentConfiguration,
    private val setupRepository: com.constitutionatlas.identity.setup.SetupRepository,
    private val mcpKeyRepository: McpKeyRepository,
    private val oauthRepository: OAuthRepository,
    private val passkeyRepository: PasskeyRepository,
    private val passwordEncoder: PasswordEncoder,
    private val sessionProperties: IdentitySessionProperties,
    private val loginProperties: IdentityLoginProperties,
    private val mfaProperties: IdentityMfaProperties,
    private val mfaService: MfaService,
    private val authAudit: AuthAudit,
    @Value("\${PUBLIC_BASE_URL:http://localhost}") private val publicBaseUrl: String,
    meterRegistry: MeterRegistry,
) {
    private val random = SecureRandom()
    private val dummyHash: String = passwordEncoder.encodeRequired("identity-timing-dummy")
    private val loginAttempts = meterRegistry.counter("identity.login.attempts")
    private val loginFailures = meterRegistry.counter("identity.login.failures")
    private val loginLockouts = meterRegistry.counter("identity.login.lockouts")

    init {
        require(loginProperties.failureThreshold > 0 && loginProperties.lockouts.isNotEmpty() && loginProperties.lockouts.all { it.seconds > 0 }) {
            "Login throttling requires a positive threshold and lockout durations"
        }
    }

    /**
     * Checks password credentials and the login throttle, then selects the next authentication step. Returns a
     * session for eligible users or a challenge when a second factor or enrollment is required.
     */
    @Transactional(noRollbackFor = [UnauthorizedException::class, TooManyRequestsException::class])
    fun login(
        email: String,
        password: String,
        clientIp: String,
        userAgent: String?,
        existingAuthorization: String?,
    ): LoginResponse {
        val normalized = email.trim().lowercase()
        if (normalized.length > 254 || password.toByteArray(Charsets.UTF_8).size > 72) throw UnauthorizedException("Invalid credentials")
        val ipKey = "ip:${clientIp.ifBlank { "unknown" }}"
        val emailKey = "email:$normalized"
        rejectIfLocked(emailKey)
        rejectIfLocked(ipKey)

        val user = identityRepository.findUserByEmail(normalized)?.let { identityRepository.lockUser(it.id) }
        rejectIfLocked(emailKey)
        rejectIfLocked(ipKey)
        val matches = passwordEncoder.matches(password, user?.passwordHash ?: dummyHash)
        if (user == null || !user.enabled || !matches || !setupAllows(user.id)) {
            loginAttempts.increment()
            loginFailures.increment()
            recordFailure(emailKey)
            recordFailure(ipKey)
            authAudit.record(
                "login_failed",
                user?.id ?: UNKNOWN_ACTOR,
                user?.id,
                user?.email,
                clientIp,
                userAgent,
            )
            throw UnauthorizedException("Invalid credentials")
        }

        identityRepository.clearThrottle(emailKey)
        identityRepository.clearThrottle(ipKey)
        loginAttempts.increment()
        val revokeHash = existingAuthorization?.let { token ->
            runCatching { Tokens.sha256Hex(Tokens.requireBearer(token)) }.getOrNull()
        }
        val dto = identityRepository.toUserDto(user)
        val hasSecondFactor = identityRepository.hasSecondFactor(user.id)
        if (dto.mfaRequired && !hasSecondFactor) {
            val challenge = mfaService.createChallenge(user.id, "enroll", revokeHash)
            return LoginResponse(
                user = dto,
                mfaEnrollmentRequired = true,
                challengeToken = challenge,
            )
        }
        if (hasSecondFactor) {
            val challenge = mfaService.createChallenge(user.id, "login", revokeHash)
            return LoginResponse(
                user = dto,
                mfaRequired = true,
                challengeToken = challenge,
            )
        }
        return issueSession(user, clientIp, userAgent, mfaVerified = false, revokeTokenHash = revokeHash)
    }

    /**
     * Completes an outstanding login challenge using TOTP or a recovery code. Locks and rechecks the owner
     * before consuming the challenge and issuing the verified session.
     */
    @Transactional(noRollbackFor = [UnauthorizedException::class, TooManyRequestsException::class])
    fun completeMfaLogin(
        challengeToken: String,
        code: String?,
        recoveryCode: String?,
        clientIp: String,
        userAgent: String?,
    ): LoginResponse {
        val challenge = mfaService.requireChallenge(challengeToken, "login")
        val user =
            identityRepository.lockUser(challenge.userId)
                ?: throw UnauthorizedException("Invalid credentials")
        if (!user.enabled) {
            throw UnauthorizedException("Invalid credentials")
        }
        mfaService.requireChallenge(challengeToken, "login")
        rejectMfaThrottle(user.id, clientIp)
        val totpOk = !code.isNullOrBlank() && mfaService.verifyEnrolledTotp(user.id, code)
        val recoveryOk =
            !totpOk &&
                !recoveryCode.isNullOrBlank() &&
                mfaService.useRecoveryCode(user.id, recoveryCode, clientIp, userAgent, user.email)
        if (!totpOk && !recoveryOk) {
            recordMfaFailure(user.id, clientIp, challenge.id)
            authAudit.record("login_failed", user.id, user.id, user.email, clientIp, userAgent)
            throw UnauthorizedException("Invalid credentials")
        }
        clearMfaThrottle(user.id, clientIp)
        if (!identityRepository.consumeChallenge(challenge.id)) throw UnauthorizedException("Invalid credentials")
        return issueSession(
            user,
            clientIp,
            userAgent,
            mfaVerified = true,
            revokeTokenHash = challenge.revokeTokenHash,
        )
    }

    /**
     * Begins TOTP enrollment for a session owner or the holder of a login enrollment challenge. An existing
     * factor requires fresh proof before adding an authenticator.
     */
    @Transactional(noRollbackFor = [UnauthorizedException::class, TooManyRequestsException::class])
    fun startEnroll(
        authorization: String?,
        challengeToken: String?,
        clientIp: String,
        userAgent: String?,
        password: String? = null,
    ): MfaEnrollStartDto {
        val (user, token) = enrollActor(authorization, challengeToken)
        if (token == null) verifyPassword(user, password.orEmpty())
        if (identityRepository.hasSecondFactor(user.id)) {
            if (authorization == null || requireSession(authorization).id != user.id) throw UnauthorizedException("Use an existing second factor")
            requireFreshStepUp(authorization)
        }
        val (secret, issuedToken) = mfaService.startEnroll(user.id, token)
        authAudit.recordMfaChange(user.id, user.email, clientIp, userAgent, mapOf("kind" to "enroll_started"))
        return MfaEnrollStartDto(
            secret = secret,
            otpauthUrl = mfaService.otpauthUrl(user.email, secret),
            qrDataUrl = mfaService.qrDataUrl(user.email, secret),
            challengeToken = issuedToken,
        )
    }

    /**
     * Verifies the code against the pending authenticator secret, consumes the enrollment challenge and returns
     * the recovery codes for the confirmed factor.
     */
    @Transactional(noRollbackFor = [UnauthorizedException::class, TooManyRequestsException::class])
    fun confirmEnroll(
        authorization: String?,
        challengeToken: String?,
        code: String,
        clientIp: String,
        userAgent: String?,
    ): MfaEnrollConfirmDto {
        val token = challengeToken?.trim().orEmpty().ifBlank { null }
        val challenge = mfaService.requireChallenge(token ?: "", "enroll")
        val user =
            identityRepository.lockUser(challenge.userId)?.takeIf { it.enabled && setupAllows(it.id) }
                ?: throw UnauthorizedException("Invalid credentials")
        mfaService.requireChallenge(token ?: "", "enroll")
        if (identityRepository.hasSecondFactor(user.id)) {
            if (authorization == null) throw UnauthorizedException("Use an existing second factor")
            requireFreshStepUp(authorization)
        }
        if (authorization != null) {
            val sessionUser = requireActiveSession(Tokens.sha256Hex(Tokens.requireBearer(authorization)))
            if (sessionUser.id != user.id) {
                throw UnauthorizedException("Invalid or expired session")
            }
        }
        rejectMfaThrottle(user.id, clientIp)
        val secret = mfaService.pendingSecret(challenge)
        if (!Totp.matches(secret, code)) {
            recordMfaFailure(user.id, clientIp, challenge.id)
            throw UnauthorizedException("Invalid credentials")
        }
        clearMfaThrottle(user.id, clientIp)
        if (!identityRepository.consumeChallenge(challenge.id)) throw UnauthorizedException("Invalid credentials")
        val recovery = mfaService.enrollConfirmed(user.id, secret)
        identityRepository.deleteChallengesForUser(user.id)
        passkeyRepository.deleteChallenges(user.id)
        authAudit.recordMfaChange(user.id, user.email, clientIp, userAgent, mapOf("kind" to "enrolled"))
        val session =
            if (authorization == null) {
                identityRepository.deleteSessionsForUser(user.id)
                issueSession(
                    user,
                    clientIp,
                    userAgent,
                    mfaVerified = true,
                    revokeTokenHash = challenge.revokeTokenHash,
                )
            } else {
                val hash = Tokens.sha256Hex(Tokens.requireBearer(authorization))
                identityRepository.deleteOtherSessions(user.id, hash)
                identityRepository.markSessionMfa(hash, Instant.now())
                null
            }
        return MfaEnrollConfirmDto(
            recoveryCodes = recovery,
            token = session?.token,
            user = session?.user ?: identityRepository.toUserDto(user, null, mfaProperties.stepUpTtl),
            expiresInSeconds = session?.expiresInSeconds,
        )
    }

    /**
     * Verifies the enrolled TOTP for the locked session owner and records fresh MFA on that session, applying
     * user and IP attempt limits.
     */
    @Transactional(noRollbackFor = [UnauthorizedException::class, TooManyRequestsException::class])
    fun stepUp(
        authorization: String?,
        code: String,
        clientIp: String,
        userAgent: String?,
    ) {
        val hash = Tokens.sha256Hex(Tokens.requireBearer(authorization))
        val user = requireLockedSession(authorization)
        rejectMfaThrottle(user.id, clientIp)
        if (!mfaService.verifyEnrolledTotp(user.id, code)) {
            recordMfaFailure(user.id, clientIp)
            throw UnauthorizedException("Invalid credentials")
        }
        clearMfaThrottle(user.id, clientIp)
        identityRepository.markSessionMfa(hash, Instant.now())
        authAudit.recordMfaChange(user.id, user.email, clientIp, userAgent, mapOf("kind" to "step_up"))
    }

    /**
     * Removes an enrolled authenticator after verifying a current code. Rejects removal when the account's role
     * requires MFA.
     */
    @Transactional(noRollbackFor = [UnauthorizedException::class, TooManyRequestsException::class])
    fun revokeMfa(
        authorization: String?,
        code: String,
        clientIp: String,
        userAgent: String?,
    ) {
        val user = requireLockedSession(authorization)
        if (identityRepository.toUserDto(user).mfaRequired) {
            throw ConflictException("MFA is required for this account")
        }
        rejectMfaThrottle(user.id, clientIp)
        if (!mfaService.verifyEnrolledTotp(user.id, code)) {
            recordMfaFailure(user.id, clientIp)
            throw UnauthorizedException("Invalid credentials")
        }
        clearMfaThrottle(user.id, clientIp)
        mfaService.revoke(user.id)
        authAudit.recordMfaChange(user.id, user.email, clientIp, userAgent, mapOf("kind" to "revoked"))
    }

    /** Requires a valid TOTP from the signed-in user before replacing their recovery-code set. */
    @Transactional(noRollbackFor = [UnauthorizedException::class, TooManyRequestsException::class])
    fun regenerateRecovery(
        authorization: String?,
        code: String,
        clientIp: String,
        userAgent: String?,
    ): MfaRecoveryDto {
        val user = requireLockedSession(authorization)
        rejectMfaThrottle(user.id, clientIp)
        if (!mfaService.verifyEnrolledTotp(user.id, code)) {
            recordMfaFailure(user.id, clientIp)
            throw UnauthorizedException("Invalid credentials")
        }
        clearMfaThrottle(user.id, clientIp)
        val codes = mfaService.replaceRecoveryCodes(user.id)
        authAudit.recordMfaChange(user.id, user.email, clientIp, userAgent, mapOf("kind" to "recovery_rotated"))
        return MfaRecoveryDto(codes)
    }

    /**
     * Resolves a bearer credential to its actor. User sessions are rechecked under the account lock. Other
     * supported credentials are resolved with their own scopes after deployment setup completes.
     */
    @Transactional(noRollbackFor = [UnauthorizedException::class])
    fun me(bearerToken: String?): UserDto {
        val token = Tokens.requireBearer(bearerToken)
        val hash = Tokens.sha256Hex(token)
        val sessionOwner = identityRepository.findUserByValidTokenHash(hash)
        if (sessionOwner != null) {
            identityRepository.lockUser(sessionOwner.id)
            val user = requireActiveSession(hash)
            identityRepository.touchSession(hash)
            return identityRepository.toUserDto(user, hash, mfaProperties.stepUpTtl)
        }
        if (setupRepository.get().completedAt == null) throw UnauthorizedException("Deployment setup is incomplete")
        val service = identityRepository.findValidServiceTokenByHash(hash)
        if (service != null) {
            identityRepository.touchServiceToken(service.id)
            return service.toUserDto()
        }
        if (token.startsWith("ca_oauth_")) {
            val access = oauthRepository.validToken(hash)
                ?.takeIf { it.resource == "${publicBaseUrl.trimEnd('/')}/mcp" }
                ?: throw UnauthorizedException("Invalid or expired session")
            val owner = identityRepository.lockUser(access.ownerId)?.takeIf { it.enabled }
                ?: throw UnauthorizedException("Invalid or expired session")
            if (oauthRepository.validToken(hash) == null) throw UnauthorizedException("Invalid or expired session")
            val roles = identityRepository.rolesForUser(owner.id)
            val scopes = access.scopes.filter { it != "ingestion:import" || roles.any { role -> role == "editor" || role == "admin" } }
            return UserDto(owner.id, owner.email, emptyList(), scopes = scopes, resource = access.resource)
        }
        val key = mcpKeyRepository.findValidByHash(hash)
            ?: throw UnauthorizedException("Invalid or expired session")
        val owner = identityRepository.lockUser(key.ownerId)
            ?.takeIf { it.enabled }
            ?: throw UnauthorizedException("Invalid or expired session")
        if (mcpKeyRepository.findValidByHash(hash) == null) throw UnauthorizedException("Invalid or expired session")
        val roles = identityRepository.rolesForUser(owner.id)
        val scopes = key.scopes.filter { it != "ingestion:import" || roles.any { role -> role == "editor" || role == "admin" } }
        mcpKeyRepository.touch(key.id)
        return UserDto(owner.id, owner.email, emptyList(), scopes = scopes)
    }

    /**
     * Sets the current account's preference to automatic or an enabled deployment language and returns the
     * updated session view.
     */
    fun updateLanguagePreference(bearerToken: String?, preference: String): UserDto {
        if (preference != "auto" && preference !in deploymentConfiguration.languages(setupRepository.get()).enabled) {
            throw BadRequestException("Unsupported language preference")
        }
        val hash = Tokens.sha256Hex(Tokens.requireBearer(bearerToken))
        val user = requireActiveSession(hash)
        identityRepository.updateLanguagePreference(user.id, preference)
        return identityRepository.toUserDto(user.copy(languagePreference = preference), hash, mfaProperties.stepUpTtl)
    }

    /** Deletes the presented session and audits the logout when its owner can be identified. */
    @Transactional
    fun logout(bearerToken: String?, clientIp: String, userAgent: String?) {
        val hash = Tokens.sha256Hex(Tokens.requireBearer(bearerToken))
        val user = identityRepository.findUserByValidTokenHash(hash)
        if (user != null) identityRepository.lockUser(user.id)
        identityRepository.deleteSessionByTokenHash(hash)
        if (user != null) {
            authAudit.record("logout", user.id, user.id, user.email, clientIp, userAgent)
        }
    }

    /** Returns the current user's sessions with the calling session marked. */
    fun listSessions(bearerToken: String?): List<SessionInfoDto> {
        val token = Tokens.requireBearer(bearerToken)
        val hash = Tokens.sha256Hex(token)
        val user = requireActiveSession(hash)
        return identityRepository.listSessions(user.id, hash)
    }

    /** Checks session ownership under lock before removing one session and auditing the revocation. */
    @Transactional
    fun revokeSession(bearerToken: String?, sessionId: UUID, clientIp: String, userAgent: String?) {
        val user = requireLockedSession(bearerToken)
        if (!identityRepository.sessionBelongsToUser(sessionId, user.id)) {
            throw UnauthorizedException("Invalid or expired session")
        }
        identityRepository.deleteSessionById(sessionId)
        authAudit.record("session_revoked", user.id, user.id, user.email, clientIp, userAgent)
    }

    /** Revokes every session owned by the signed-in account, including the caller's. */
    @Transactional
    fun revokeAllSessions(bearerToken: String?, clientIp: String, userAgent: String?) {
        val user = requireLockedSession(bearerToken)
        identityRepository.deleteSessionsForUser(user.id)
        authAudit.record("session_revoked", user.id, user.id, user.email, clientIp, userAgent, mapOf("scope" to "all"))
    }

    /** Removes sessions past their absolute lifetime or the configured inactivity timeout. */
    fun purgeExpired() {
        val idleCutoff = Instant.now().minus(sessionProperties.idleTimeout)
        identityRepository.deleteExpiredSessions(idleCutoff)
    }

    /**
     * Returns the active session owner only when a second factor is enrolled and this session has fresh MFA
     * proof.
     */
    fun requireFreshStepUp(authorization: String?): StoredUser {
        val hash = Tokens.sha256Hex(Tokens.requireBearer(authorization))
        val user = requireActiveSession(hash)
        val dto = identityRepository.toUserDto(user, hash, mfaProperties.stepUpTtl)
        if (!identityRepository.hasSecondFactor(user.id) || !identityRepository.sessionMfaVerified(hash) || !dto.stepUpFresh) {
            throw StepUpRequiredException()
        }
        return user
    }

    /** Issues an MFA-verified session for the user returned by a successful passkey assertion. */
    @Transactional
    fun issuePasskeySession(user: StoredUser, clientIp: String, userAgent: String?): LoginResponse =
        issueSession(user, clientIp, userAgent, mfaVerified = true, revokeTokenHash = null)

    /**
     * Rechecks the locked account, required factor and setup eligibility before minting a bearer token. Stores
     * its hash and expiry, records successful login and returns the plaintext once.
     */
    private fun issueSession(
        user: StoredUser,
        clientIp: String,
        userAgent: String?,
        mfaVerified: Boolean,
        revokeTokenHash: String?,
    ): LoginResponse {
        val current = identityRepository.lockUser(user.id)?.takeIf { it.enabled && it.passwordHash == user.passwordHash }
            ?: throw UnauthorizedException("Invalid credentials")
        if (identityRepository.toUserDto(current).mfaRequired && !mfaVerified) throw UnauthorizedException("Second factor required")
        if (!setupAllows(user.id)) throw UnauthorizedException("Deployment setup is incomplete")
        if (!revokeTokenHash.isNullOrBlank()) {
            identityRepository.deleteSessionByTokenHash(revokeTokenHash)
        }
        purgeExpired()
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        val expiresAt = now.plus(sessionProperties.absoluteTimeout)
        val token = Tokens.urlToken(random)
        val hash = Tokens.sha256Hex(token)
        identityRepository.insertSession(
            user.id,
            hash,
            expiresAt,
            now,
            mfaVerifiedAt = if (mfaVerified) now else null,
            stepUpAt = if (mfaVerified) now else null,
        )
        authAudit.record("login_succeeded", user.id, user.id, user.email, clientIp, userAgent)
        return LoginResponse(
            token = token,
            user = identityRepository.toUserDto(user, hash, mfaProperties.stepUpTtl),
            expiresInSeconds = sessionProperties.absoluteTimeout.seconds,
        )
    }

    /** Resolves and locks the account from a live enrollment challenge or an existing session. */
    private fun enrollActor(
        authorization: String?,
        challengeToken: String?,
    ): Pair<StoredUser, String?> {
        if (!challengeToken.isNullOrBlank()) {
            val challenge = mfaService.requireChallenge(challengeToken, "enroll")
            val user =
                identityRepository.lockUser(challenge.userId)?.takeIf { it.enabled }
                    ?: throw UnauthorizedException("Invalid credentials")
            if (!setupAllows(user.id)) throw UnauthorizedException("Deployment setup is incomplete")
            return user to challengeToken
        }
        val user = requireLockedSession(authorization)
        return user to null
    }

    /** Resolves a bearer credential through the user-session checks. */
    fun requireSession(authorization: String?): StoredUser =
        requireActiveSession(Tokens.sha256Hex(Tokens.requireBearer(authorization)))

    /** Call inside a credential mutation transaction, then recheck after any revocation wins the lock. */
    fun requireLockedSession(authorization: String?): StoredUser {
        val user = requireSession(authorization)
        identityRepository.lockUser(user.id) ?: throw UnauthorizedException("Invalid credentials")
        return requireSession(authorization)
    }

    /** Locks and revalidates the calling user session, then checks the owner's current administrator role. */
    @Transactional(noRollbackFor = [UnauthorizedException::class])
    fun requireAdminSession(authorization: String?): StoredUser {
        val user = requireLockedSession(authorization)
        if ("admin" !in identityRepository.rolesForUser(user.id)) throw ForbiddenException("Administrator role required")
        return user
    }

    /** Reauthentication has its own owner-scoped budget, including callers with a stolen session. */
    fun verifyPassword(user: StoredUser, password: String) {
        val key = "reauth:${user.id}"
        rejectIfLocked(key)
        if (password.toByteArray(Charsets.UTF_8).size > 72 || !passwordEncoder.matches(password, user.passwordHash)) {
            recordFailure(key)
            throw UnauthorizedException("Invalid credentials")
        }
        identityRepository.clearThrottle(key)
    }

    /**
     * Ends the user's sessions except an optional [keepSessionHash], clears pending MFA and passkey
     * challenges, and revokes MCP keys, OAuth codes and access tokens. Registered passkeys, TOTP
     * enrollment and independently managed service tokens persist.
     */
    fun revokeCredentials(userId: UUID, keepSessionHash: String? = null) {
        if (keepSessionHash == null) {
            identityRepository.deleteSessionsForUser(userId)
        } else {
            identityRepository.deleteOtherSessions(userId, keepSessionHash)
        }
        identityRepository.deleteChallengesForUser(userId)
        passkeyRepository.deleteChallenges(userId)
        mcpKeyRepository.revokeAll(userId)
        oauthRepository.revokeAll(userId)
    }

    /** Rejects the request if any supplied throttle key is still locked. */
    fun rejectLocked(vararg keys: String) {
        keys.forEach { rejectIfLocked(it) }
    }

    /** Charges a failed attempt to each supplied throttle key. */
    fun recordLockedFailure(vararg keys: String) {
        keys.forEach { recordFailure(it) }
    }

    /** Builds separate throttle keys for the MFA account and client IP. */
    private fun mfaKeys(userId: UUID, clientIp: String): Pair<String, String> =
        "mfa:$userId" to "mfa-ip:${clientIp.ifBlank { "unknown" }}"

    /** Checks both the account and network MFA lockouts before accepting an attempt. */
    private fun rejectMfaThrottle(userId: UUID, clientIp: String) {
        val (userKey, ipKey) = mfaKeys(userId, clientIp)
        rejectIfLocked(userKey)
        rejectIfLocked(ipKey)
    }

    /** Clears the account and IP failure counters after successful verification. */
    private fun clearMfaThrottle(userId: UUID, clientIp: String) {
        val (userKey, ipKey) = mfaKeys(userId, clientIp)
        identityRepository.clearThrottle(userKey)
        identityRepository.clearThrottle(ipKey)
    }

    /** Charges a failed second-factor attempt to the account and IP counters. */
    private fun recordMfaFailure(userId: UUID, clientIp: String, challengeId: UUID? = null) {
        val (userKey, ipKey) = mfaKeys(userId, clientIp)
        recordFailure(userKey)
        recordFailure(ipKey)
        if (challengeId != null) {
            val lockedUntil = identityRepository.findThrottle(userKey)?.lockedUntil
            if (lockedUntil != null && lockedUntil.isAfter(Instant.now())) {
                identityRepository.deleteChallenge(challengeId)
            }
        }
    }

    /** Checks whether setup has completed or the caller is its designated administrator. */
    private fun setupAllows(userId: UUID): Boolean {
        val setup = setupRepository.get()
        return setup.completedAt != null || setup.bootstrapAdminId == userId
    }

    /** Resolves a valid user session and enforces the account, setup and inactivity checks. */
    private fun requireActiveSession(tokenHash: String) =
        identityRepository.findUserByValidTokenHash(tokenHash)?.takeIf { setupAllows(it.id) }?.also {
            if (identityRepository.toUserDto(it).mfaRequired && !identityRepository.sessionMfaVerified(tokenHash)) {
                identityRepository.deleteSessionByTokenHash(tokenHash)
                throw UnauthorizedException("Second factor required")
            }
            val lastSeen = identityRepository.lastSeenAt(tokenHash) ?: throw UnauthorizedException("Invalid or expired session")
            if (lastSeen.isBefore(Instant.now().minus(sessionProperties.idleTimeout))) {
                identityRepository.deleteSessionByTokenHash(tokenHash)
                throw UnauthorizedException("Invalid or expired session")
            }
        } ?: throw UnauthorizedException("Invalid or expired session")

    /** Rejects a throttle key whose recorded lockout deadline is still in the future. */
    private fun rejectIfLocked(key: String) {
        val throttle = identityRepository.findThrottle(key) ?: return
        val lockedUntil = throttle.lockedUntil ?: return
        if (lockedUntil.isAfter(Instant.now())) {
            loginLockouts.increment()
            throw TooManyRequestsException()
        }
    }

    /** Advances the failure count using the configured threshold and lockout durations. */
    private fun recordFailure(key: String) {
        identityRepository.recordThrottleFailure(key, loginProperties.failureThreshold, loginProperties.lockouts.map { it.seconds })
    }

    companion object {
        private val UNKNOWN_ACTOR = UUID.fromString("00000000-0000-4000-8000-000000000000")
    }
}
