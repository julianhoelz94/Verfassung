package com.constitutionatlas.identity.repo

import com.constitutionatlas.identity.api.ServiceTokenDto
import com.constitutionatlas.identity.api.SessionInfoDto
import com.constitutionatlas.identity.api.UserDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

data class StoredUser(
    val id: UUID,
    val email: String,
    val passwordHash: String,
    val enabled: Boolean = true,
    val createdAt: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC),
    val languagePreference: String = "auto",
)

data class StoredThrottle(
    val failureCount: Int,
    val lockedUntil: Instant?,
)

data class StoredInvite(
    val id: UUID,
    val userId: UUID,
    val expiresAt: Instant,
    val usedAt: Instant?,
)

data class StoredPasswordReset(
    val id: UUID,
    val userId: UUID,
    val expiresAt: Instant,
    val usedAt: Instant?,
)

data class StoredRegistrationVerification(
    val id: UUID,
    val userId: UUID,
    val expiresAt: Instant,
    val usedAt: Instant?,
)

data class StoredMfaChallenge(
    val id: UUID,
    val userId: UUID,
    val purpose: String,
    val pendingSecretCipher: String?,
    val revokeTokenHash: String?,
    val expiresAt: Instant,
)

data class StoredServiceToken(
    val id: UUID,
    val name: String,
    val tokenHash: String,
    val scopes: List<String>,
    val createdBy: UUID,
    val createdAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val lastUsedAt: OffsetDateTime?,
    val revokedAt: OffsetDateTime?,
)

/** Builds the service-token management view with its scopes, lifetime and usage metadata. */
fun StoredServiceToken.toDto(): ServiceTokenDto =
    ServiceTokenDto(
        id = id,
        name = name,
        scopes = scopes,
        createdAt = createdAt,
        expiresAt = expiresAt,
        lastUsedAt = lastUsedAt,
        revokedAt = revokedAt,
    )

/** Represents this credential as a service actor with its token scopes and an empty role list. */
fun StoredServiceToken.toUserDto(): UserDto =
    UserDto(
        id = id,
        email = "service:$name",
        roles = emptyList(),
        scopes = scopes,
        mfaEnabled = false,
        mfaRequired = false,
        stepUpFresh = true,
    )

@Repository
class IdentityRepository(private val jdbc: JdbcTemplate) {
    /** Looks up the stored role identifier by name. */
    fun findRoleId(name: String): UUID? =
        jdbc.query(
            "SELECT id FROM roles WHERE name = ?",
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            name,
        ).firstOrNull()

    /** Looks up an account using case-insensitive email matching. */
    fun findUserByEmail(email: String): StoredUser? =
        jdbc.query(
            "SELECT id, email, password_hash, enabled, created_at, language_preference FROM users WHERE lower(email) = lower(?)",
            userMapper,
            email,
        ).firstOrNull()

    /** Returns the stored account for an identifier, or null if it has been removed. */
    fun findUserById(id: UUID): StoredUser? =
        jdbc.query(
            "SELECT id, email, password_hash, enabled, created_at, language_preference FROM users WHERE id = ?",
            userMapper,
            id,
        ).firstOrNull()

    /** Serialize credential issuance and account revocation for this owner within a transaction. */
    fun lockUser(id: UUID): StoredUser? =
        jdbc.query(
            "SELECT id, email, password_hash, enabled, created_at, language_preference FROM users WHERE id = ? FOR UPDATE",
            userMapper,
            id,
        ).firstOrNull()

    /** Lists stored accounts in email order for the administrator's directory. */
    fun listUsers(): List<StoredUser> =
        jdbc.query(
            "SELECT id, email, password_hash, enabled, created_at, language_preference FROM users ORDER BY email",
            userMapper,
        )

    /** Creates an account with the supplied password hash and initial enabled state and returns its identifier. */
    fun insertUser(email: String, passwordHash: String, enabled: Boolean = true): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO users (id, email, password_hash, enabled) VALUES (?, ?, ?, ?)",
            id,
            email.lowercase(),
            passwordHash,
            enabled,
        )
        return id
    }

    /** Replaces the account's stored password hash. */
    fun updatePasswordHash(userId: UUID, passwordHash: String) {
        jdbc.update("UPDATE users SET password_hash = ? WHERE id = ?", passwordHash, userId)
    }

    /** Persists the account's preferred interface language. */
    fun updateLanguagePreference(userId: UUID, preference: String) {
        jdbc.update("UPDATE users SET language_preference = ? WHERE id = ?", preference, userId)
    }

    /** Adds a role membership and tolerates an existing assignment. */
    fun assignRole(userId: UUID, roleId: UUID) {
        jdbc.update(
            """
            INSERT INTO user_roles (user_id, role_id) VALUES (?, ?)
            ON CONFLICT DO NOTHING
            """.trimIndent(),
            userId,
            roleId,
        )
    }

    /** Returns the names of the roles assigned to an account. */
    fun rolesForUser(userId: UUID): List<String> =
        jdbc.query(
            """
            SELECT r.name
            FROM roles r
            JOIN user_roles ur ON ur.role_id = r.id
            WHERE ur.user_id = ?
            ORDER BY r.name
            """.trimIndent(),
            { rs, _ -> rs.getString("name") },
            userId,
        )

    /**
     * Builds the account view with its roles and factor status. With a session hash, it also evaluates that
     * session's authentication evidence.
     */
    fun toUserDto(
        user: StoredUser,
        tokenHash: String? = null,
        stepUpTtl: java.time.Duration = java.time.Duration.ofMinutes(5),
    ): UserDto {
        val roles = rolesForUser(user.id)
        val enabled = mfaEnabled(user.id)
        val required = roles.any { it == "admin" || it == "publisher" }
        val stepUpAt = tokenHash?.let { stepUpAt(it) }
        val stepUpFresh = stepUpAt != null && stepUpAt.isAfter(Instant.now().minus(stepUpTtl))
        return UserDto(
            id = user.id,
            email = user.email,
            roles = roles,
            mfaEnabled = enabled,
            mfaRequired = required,
            stepUpFresh = stepUpFresh,
            languagePreference = user.languagePreference,
        )
    }

    /** Persists the session token hash, expiry and last activity together with its MFA and step-up timestamps. */
    fun insertSession(
        userId: UUID,
        tokenHash: String,
        expiresAt: OffsetDateTime,
        lastSeenAt: OffsetDateTime,
        mfaVerifiedAt: OffsetDateTime? = null,
        stepUpAt: OffsetDateTime? = lastSeenAt,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO sessions (id, user_id, token_hash, expires_at, last_seen_at, mfa_verified_at, step_up_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            userId,
            tokenHash,
            Timestamp.from(expiresAt.toInstant()),
            Timestamp.from(lastSeenAt.toInstant()),
            mfaVerifiedAt?.let { Timestamp.from(it.toInstant()) },
            stepUpAt?.let { Timestamp.from(it.toInstant()) },
        )
        return id
    }

    /** Resolves the token hash only to an enabled user whose session has not expired. */
    fun findUserByValidTokenHash(tokenHash: String): StoredUser? =
        jdbc.query(
            """
            SELECT u.id, u.email, u.password_hash, u.enabled, u.created_at, u.language_preference
            FROM sessions s
            JOIN users u ON u.id = s.user_id
            WHERE s.token_hash = ?
              AND s.expires_at > NOW()
              AND u.enabled = TRUE
            """.trimIndent(),
            userMapper,
            tokenHash,
        ).firstOrNull()

    /** Returns the database identifier of the session matching the hash. */
    fun findSessionIdByTokenHash(tokenHash: String): UUID? =
        jdbc.query(
            "SELECT id FROM sessions WHERE token_hash = ?",
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            tokenHash,
        ).firstOrNull()

    /** Reads the session's last recorded activity for the idle-timeout check. */
    fun lastSeenAt(tokenHash: String): Instant? =
        jdbc.query(
            "SELECT last_seen_at FROM sessions WHERE token_hash = ?",
            { rs, _ -> rs.getTimestamp("last_seen_at").toInstant() },
            tokenHash,
        ).firstOrNull()

    /** Records current activity for the session identified by its token hash. */
    fun touchSession(tokenHash: String) {
        jdbc.update("UPDATE sessions SET last_seen_at = NOW() WHERE token_hash = ?", tokenHash)
    }

    /** Stores a new service credential's secret hash, scopes, creator and expiry. */
    fun insertServiceToken(
        name: String,
        tokenHash: String,
        scopes: List<String>,
        createdBy: UUID,
        expiresAt: OffsetDateTime,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update { connection ->
            val statement =
                connection.prepareStatement(
                    """
                    INSERT INTO service_tokens (id, name, token_hash, scopes, created_by, expires_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                )
            statement.setObject(1, id)
            statement.setString(2, name)
            statement.setString(3, tokenHash)
            statement.setArray(4, connection.createArrayOf("text", scopes.toTypedArray()))
            statement.setObject(5, createdBy)
            statement.setTimestamp(6, Timestamp.from(expiresAt.toInstant()))
            statement
        }
        return id
    }

    /** Replaces the scope list for the named, unrevoked service credential and reports whether a row matched. */
    fun replaceActiveServiceTokenScopes(name: String, scopes: List<String>): Boolean {
        val updated =
            jdbc.update { connection ->
                val statement =
                    connection.prepareStatement(
                        """
                        UPDATE service_tokens
                        SET scopes = ?
                        WHERE name = ? AND revoked_at IS NULL
                        """.trimIndent(),
                    )
                statement.setArray(1, connection.createArrayOf("text", scopes.toTypedArray()))
                statement.setString(2, name)
                statement
            }
        return updated > 0
    }

    /** Returns a service credential only while its hash matches and it is unrevoked and unexpired. */
    fun findValidServiceTokenByHash(tokenHash: String): StoredServiceToken? =
        jdbc.query(
            """
            SELECT id, name, token_hash, scopes, created_by, created_at, expires_at, last_used_at, revoked_at
            FROM service_tokens
            WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > NOW()
            """.trimIndent(),
            serviceTokenMapper,
            tokenHash,
        ).firstOrNull()

    /** Loads a service token's persisted state for administrative inspection. */
    fun findServiceTokenById(id: UUID): StoredServiceToken? =
        jdbc.query(
            """
            SELECT id, name, token_hash, scopes, created_by, created_at, expires_at, last_used_at, revoked_at
            FROM service_tokens
            WHERE id = ?
            """.trimIndent(),
            serviceTokenMapper,
            id,
        ).firstOrNull()

    /** Looks up the named service token whose revocation timestamp is absent. */
    fun findActiveServiceTokenByName(name: String): StoredServiceToken? =
        jdbc.query(
            """
            SELECT id, name, token_hash, scopes, created_by, created_at, expires_at, last_used_at, revoked_at
            FROM service_tokens
            WHERE name = ? AND revoked_at IS NULL
            """.trimIndent(),
            serviceTokenMapper,
            name,
        ).firstOrNull()

    /** Returns stored service tokens for the administrative inventory. */
    fun listServiceTokens(): List<StoredServiceToken> =
        jdbc.query(
            """
            SELECT id, name, token_hash, scopes, created_by, created_at, expires_at, last_used_at, revoked_at
            FROM service_tokens
            ORDER BY created_at DESC
            """.trimIndent(),
            serviceTokenMapper,
        )

    /** Sets the expiry for the named, unrevoked service credential. */
    fun renewActiveServiceTokenExpiry(name: String, expiresAt: OffsetDateTime): Boolean =
        jdbc.update(
            "UPDATE service_tokens SET expires_at = ? WHERE name = ? AND revoked_at IS NULL",
            Timestamp.from(expiresAt.toInstant()),
            name,
        ) > 0

    /** Replaces the secret hash and expiry for the specified unrevoked credential. */
    fun rotateServiceToken(id: UUID, tokenHash: String, expiresAt: OffsetDateTime): Boolean =
        jdbc.update(
            """
            UPDATE service_tokens
            SET token_hash = ?, expires_at = ?, last_used_at = NULL
            WHERE id = ? AND revoked_at IS NULL
            """.trimIndent(),
            tokenHash,
            Timestamp.from(expiresAt.toInstant()),
            id,
        ) > 0

    /** Records when the service credential was last used. */
    fun touchServiceToken(id: UUID) {
        jdbc.update("UPDATE service_tokens SET last_used_at = NOW() WHERE id = ?", id)
    }

    /** Marks the service credential revoked and reports whether the update matched. */
    fun revokeServiceToken(id: UUID): Boolean =
        jdbc.update(
            "UPDATE service_tokens SET revoked_at = NOW() WHERE id = ? AND revoked_at IS NULL",
            id,
        ) > 0

    /**
     * Lists the user's sessions in creation order, newest first, and marks the entry matching the current token.
     */
    fun listSessions(userId: UUID, currentTokenHash: String): List<SessionInfoDto> =
        jdbc.query(
            """
            SELECT id, created_at, last_seen_at, token_hash
            FROM sessions
            WHERE user_id = ?
            ORDER BY created_at DESC
            """.trimIndent(),
            { rs, _ ->
                SessionInfoDto(
                    id = rs.getObject("id", UUID::class.java),
                    createdAt = rs.getTimestamp("created_at").toInstant().atOffset(ZoneOffset.UTC),
                    lastSeenAt = rs.getTimestamp("last_seen_at").toInstant().atOffset(ZoneOffset.UTC),
                    current = rs.getString("token_hash") == currentTokenHash,
                )
            },
            userId,
        )

    /** Checks that the requested session belongs to the supplied account before revocation. */
    fun sessionBelongsToUser(sessionId: UUID, userId: UUID): Boolean {
        val count =
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE id = ? AND user_id = ?",
                Int::class.java,
                sessionId,
                userId,
            )
        return (count ?: 0) > 0
    }

    /** Removes the session with this database identifier. */
    fun deleteSessionById(sessionId: UUID) {
        jdbc.update("DELETE FROM sessions WHERE id = ?", sessionId)
    }

    /** Removes every session owned by the account. */
    fun deleteSessionsForUser(userId: UUID) {
        jdbc.update("DELETE FROM sessions WHERE user_id = ?", userId)
    }

    /** Removes the account's sessions except the one identified by the supplied token hash. */
    fun deleteOtherSessions(userId: UUID, keepTokenHash: String) {
        jdbc.update("DELETE FROM sessions WHERE user_id = ? AND token_hash <> ?", userId, keepTokenHash)
    }

    /** Removes a session using the hash of its bearer credential. */
    fun deleteSessionByTokenHash(tokenHash: String) {
        jdbc.update("DELETE FROM sessions WHERE token_hash = ?", tokenHash)
    }

    /** Deletes sessions past their absolute expiration or idle cutoff. */
    fun deleteExpiredSessions(idleCutoff: Instant) {
        jdbc.update(
            "DELETE FROM sessions WHERE expires_at < NOW() OR last_seen_at < ?",
            Timestamp.from(idleCutoff),
        )
    }

    /** Reads the failure count and lockout deadline for a throttle key. */
    fun findThrottle(key: String): StoredThrottle? =
        jdbc.query(
            "SELECT failure_count, locked_until FROM login_throttle WHERE throttle_key = ?",
            { rs, _ ->
                StoredThrottle(
                    failureCount = rs.getInt("failure_count"),
                    lockedUntil = rs.getTimestamp("locked_until")?.toInstant(),
                )
            },
            key,
        ).firstOrNull()

    /**
     * Atomically records a failed attempt. Once the threshold is reached, the accumulated count selects a
     * lockout duration.
     */
    fun recordThrottleFailure(key: String, threshold: Int, lockoutSeconds: List<Long>) {
        jdbc.update(
            """
            INSERT INTO login_throttle (throttle_key, failure_count, locked_until, updated_at)
            VALUES (?, 1, CASE WHEN 1 >= ? THEN NOW() + ? * INTERVAL '1 second' ELSE NULL END, NOW())
            ON CONFLICT (throttle_key) DO UPDATE SET
              failure_count = login_throttle.failure_count + 1,
              locked_until = CASE WHEN login_throttle.failure_count + 1 >= ?
                THEN NOW() + (?::bigint[])[LEAST((login_throttle.failure_count + 1 - ?) / ? + 1, ?)] * INTERVAL '1 second'
                ELSE NULL END,
              updated_at = NOW()
            """.trimIndent(),
            key,
            threshold,
            lockoutSeconds.first(),
            threshold,
            "{${lockoutSeconds.joinToString(",")}}",
            threshold,
            threshold,
            lockoutSeconds.size,
        )
    }

    /** Clears accumulated failures and lockout state for the throttle key. */
    fun clearThrottle(key: String) {
        jdbc.update("DELETE FROM login_throttle WHERE throttle_key = ?", key)
    }

    /** Persists whether the specified account may authenticate. */
    fun setEnabled(userId: UUID, enabled: Boolean) {
        jdbc.update("UPDATE users SET enabled = ? WHERE id = ?", enabled, userId)
    }

    /** Removes the account's current role assignments before a replacement. */
    fun clearRoles(userId: UUID) {
        jdbc.update("DELETE FROM user_roles WHERE user_id = ?", userId)
    }

    /** Stores an invitation's token hash and expiry for the account. */
    fun insertInvite(userId: UUID, tokenHash: String, expiresAt: Instant): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO invites (id, user_id, token_hash, expires_at)
            VALUES (?, ?, ?, ?)
            """.trimIndent(),
            id,
            userId,
            tokenHash,
            Timestamp.from(expiresAt),
        )
        return id
    }

    /** Loads the invitation, including use and expiry timestamps, for the presented token hash. */
    fun findInviteByTokenHash(tokenHash: String): StoredInvite? =
        jdbc.query(
            "SELECT id, user_id, expires_at, used_at FROM invites WHERE token_hash = ?",
            inviteMapper,
            tokenHash,
        ).firstOrNull()

    /** Finds the most recent unused invite for an account. */
    fun findUnusedInvite(userId: UUID): StoredInvite? =
        jdbc.query(
            """
            SELECT id, user_id, expires_at, used_at
            FROM invites
            WHERE user_id = ? AND used_at IS NULL
            ORDER BY created_at DESC
            """.trimIndent(),
            inviteMapper,
            userId,
        ).firstOrNull()

    /** Deletes the account's outstanding invitations. */
    fun deleteUnusedInvites(userId: UUID) {
        jdbc.update("DELETE FROM invites WHERE user_id = ? AND used_at IS NULL", userId)
    }

    /** Marks the invitation used only if it is still unused and unexpired. */
    fun consumeInvite(id: UUID): Boolean =
        jdbc.update("UPDATE invites SET used_at = NOW() WHERE id = ? AND used_at IS NULL AND expires_at > NOW()", id) == 1

    /** Stores the hash and expiry of a registration confirmation token. */
    fun insertRegistrationVerification(userId: UUID, tokenHash: String, expiresAt: Instant) {
        jdbc.update("DELETE FROM registration_verifications WHERE user_id = ? AND used_at IS NULL", userId)
        jdbc.update(
            "INSERT INTO registration_verifications (id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?)",
            UUID.randomUUID(),
            userId,
            tokenHash,
            Timestamp.from(expiresAt),
        )
    }

    /** Retrieves the registration verification record matching a token hash. */
    fun findRegistrationVerification(tokenHash: String): StoredRegistrationVerification? =
        jdbc.query(
            "SELECT id, user_id, expires_at, used_at FROM registration_verifications WHERE token_hash = ?",
            { rs, _ ->
                StoredRegistrationVerification(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("user_id", UUID::class.java),
                    rs.getTimestamp("expires_at").toInstant(),
                    rs.getTimestamp("used_at")?.toInstant(),
                )
            },
            tokenHash,
        ).firstOrNull()

    /** Checks whether the user still has an unused registration verification. */
    fun hasPendingRegistration(userId: UUID): Boolean =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM registration_verifications WHERE user_id = ? AND used_at IS NULL)",
            Boolean::class.java,
            userId,
        ) ?: false

    /** Deletes the user's unused registration verification records. */
    fun deletePendingRegistrations(userId: UUID) {
        jdbc.update("DELETE FROM registration_verifications WHERE user_id = ? AND used_at IS NULL", userId)
    }

    /** Claims a live, unused registration verification and reports whether this caller succeeded. */
    fun consumeRegistrationVerification(id: UUID): Boolean =
        jdbc.update(
            "UPDATE registration_verifications SET used_at = NOW() WHERE id = ? AND used_at IS NULL AND expires_at > NOW()",
            id,
        ) == 1

    /** Stores a password reset token hash and its expiry for the account. */
    fun insertPasswordReset(userId: UUID, tokenHash: String, expiresAt: Instant): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO password_resets (id, user_id, token_hash, expires_at)
            VALUES (?, ?, ?, ?)
            """.trimIndent(),
            id,
            userId,
            tokenHash,
            Timestamp.from(expiresAt),
        )
        return id
    }

    /** Loads the password reset record matching the presented token hash. */
    fun findPasswordResetByTokenHash(tokenHash: String): StoredPasswordReset? =
        jdbc.query(
            "SELECT id, user_id, expires_at, used_at FROM password_resets WHERE token_hash = ?",
            resetMapper,
            tokenHash,
        ).firstOrNull()

    /** Removes all outstanding password resets for the user. */
    fun deleteUnusedResets(userId: UUID) {
        jdbc.update("DELETE FROM password_resets WHERE user_id = ? AND used_at IS NULL", userId)
    }

    /** Marks a live password reset used once and reports whether the update succeeded. */
    fun consumePasswordReset(id: UUID): Boolean =
        jdbc.update("UPDATE password_resets SET used_at = NOW() WHERE id = ? AND used_at IS NULL AND expires_at > NOW()", id) == 1

    /** Checks whether the account has any registered WebAuthn credentials. */
    fun hasPasskeys(userId: UUID): Boolean =
        jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM passkey_credentials WHERE user_id = ?)", Boolean::class.java, userId) == true

    /** Checks for an enrolled TOTP secret or a registered passkey. */
    fun hasSecondFactor(userId: UUID): Boolean = mfaEnabled(userId) || hasPasskeys(userId)

    /** Checks whether the session has recorded a successful second factor. */
    fun sessionMfaVerified(tokenHash: String): Boolean =
        jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM sessions WHERE token_hash = ? AND mfa_verified_at IS NOT NULL)", Boolean::class.java, tokenHash) == true

    /** Checks whether the account has an enrolled TOTP secret. */
    fun mfaEnabled(userId: UUID): Boolean {
        val count =
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_mfa WHERE user_id = ?",
                Int::class.java,
                userId,
            )
        return (count ?: 0) > 0
    }

    /** Returns the encrypted enrolled TOTP secret, if one exists. */
    fun findMfaSecretCipher(userId: UUID): String? =
        jdbc.query(
            "SELECT totp_secret_cipher FROM user_mfa WHERE user_id = ?",
            { rs, _ -> rs.getString("totp_secret_cipher") },
            userId,
        ).firstOrNull()

    /** Stores the account's encrypted authenticator secret, replacing any prior enrollment. */
    fun upsertMfaSecret(userId: UUID, cipher: String) {
        jdbc.update(
            """
            INSERT INTO user_mfa (user_id, totp_secret_cipher, enrolled_at)
            VALUES (?, ?, NOW())
            ON CONFLICT (user_id) DO UPDATE SET
              totp_secret_cipher = EXCLUDED.totp_secret_cipher,
              enrolled_at = NOW()
            """.trimIndent(),
            userId,
            cipher,
        )
    }

    /** Removes the account's TOTP enrollment and recovery codes. */
    fun deleteMfa(userId: UUID) {
        jdbc.update("DELETE FROM mfa_recovery_codes WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_mfa WHERE user_id = ?", userId)
    }

    /** Stores the hash of a new single-use recovery code for the account. */
    fun insertRecoveryCode(userId: UUID, codeHash: String): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO mfa_recovery_codes (id, user_id, code_hash)
            VALUES (?, ?, ?)
            """.trimIndent(),
            id,
            userId,
            codeHash,
        )
        return id
    }

    /** Removes the account's existing recovery-code set. */
    fun deleteRecoveryCodes(userId: UUID) {
        jdbc.update("DELETE FROM mfa_recovery_codes WHERE user_id = ?", userId)
    }

    /** The conditional update claims a code once, including concurrent login/step-up requests. */
    fun consumeRecoveryCode(userId: UUID, codeHash: String): Boolean =
        jdbc.update(
            "UPDATE mfa_recovery_codes SET used_at = NOW() WHERE user_id = ? AND code_hash = ? AND used_at IS NULL",
            userId,
            codeHash,
        ) == 1

    /** Stores a time-limited MFA challenge bound to an account and purpose. */
    fun insertChallenge(
        userId: UUID,
        tokenHash: String,
        purpose: String,
        expiresAt: Instant,
        pendingSecretCipher: String? = null,
        revokeTokenHash: String? = null,
    ): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO mfa_challenges (
              id, user_id, token_hash, purpose, pending_secret_cipher, revoke_token_hash, expires_at
            )
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            userId,
            tokenHash,
            purpose,
            pendingSecretCipher,
            revokeTokenHash,
            Timestamp.from(expiresAt),
        )
        return id
    }

    /** Loads the MFA challenge identified by the hash of its presented token. */
    fun findChallengeByTokenHash(tokenHash: String): StoredMfaChallenge? =
        jdbc.query(
            """
            SELECT id, user_id, purpose, pending_secret_cipher, revoke_token_hash, expires_at
            FROM mfa_challenges
            WHERE token_hash = ?
            """.trimIndent(),
            challengeMapper,
            tokenHash,
        ).firstOrNull()

    /** Attaches the encrypted, unconfirmed TOTP secret to the enrollment challenge. */
    fun setChallengePendingSecret(id: UUID, cipher: String) {
        jdbc.update("UPDATE mfa_challenges SET pending_secret_cipher = ? WHERE id = ?", cipher, id)
    }

    /** Removes the specified MFA challenge. */
    fun deleteChallenge(id: UUID) {
        jdbc.update("DELETE FROM mfa_challenges WHERE id = ?", id)
    }

    /** Deletes the still-live MFA challenge and reports whether this caller consumed it. */
    fun consumeChallenge(id: UUID): Boolean =
        jdbc.update("DELETE FROM mfa_challenges WHERE id = ? AND expires_at > NOW()", id) == 1

    /** Drops the user's MFA challenges, optionally restricting deletion to one purpose. */
    fun deleteChallengesForUser(userId: UUID, purpose: String? = null) {
        if (purpose == null) {
            jdbc.update("DELETE FROM mfa_challenges WHERE user_id = ?", userId)
        } else {
            jdbc.update("DELETE FROM mfa_challenges WHERE user_id = ? AND purpose = ?", userId, purpose)
        }
    }

    /** Reads the session's most recent step-up verification time. */
    fun stepUpAt(tokenHash: String): Instant? =
        jdbc.query(
            "SELECT step_up_at FROM sessions WHERE token_hash = ?",
            { rs, _ -> rs.getTimestamp("step_up_at")?.toInstant() },
            tokenHash,
        ).firstOrNull()

    /** Records successful MFA and step-up at the same instant on this session. */
    fun markSessionMfa(tokenHash: String, at: Instant) {
        jdbc.update(
            "UPDATE sessions SET mfa_verified_at = ?, step_up_at = ? WHERE token_hash = ?",
            Timestamp.from(at),
            Timestamp.from(at),
            tokenHash,
        )
    }

    /** Clears MFA and step-up evidence on all sessions belonging to the account. */
    fun clearSessionMfa(userId: UUID) {
        jdbc.update(
            "UPDATE sessions SET mfa_verified_at = NULL, step_up_at = NULL WHERE user_id = ?",
            userId,
        )
    }

    private val challengeMapper = RowMapper { rs, _ ->
        StoredMfaChallenge(
            id = rs.getObject("id", UUID::class.java),
            userId = rs.getObject("user_id", UUID::class.java),
            purpose = rs.getString("purpose"),
            pendingSecretCipher = rs.getString("pending_secret_cipher"),
            revokeTokenHash = rs.getString("revoke_token_hash"),
            expiresAt = rs.getTimestamp("expires_at").toInstant(),
        )
    }

    private val serviceTokenMapper = RowMapper { rs, _ ->
        StoredServiceToken(
            id = rs.getObject("id", UUID::class.java),
            name = rs.getString("name"),
            tokenHash = rs.getString("token_hash"),
            scopes = scopesFrom(rs.getArray("scopes")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            createdAt = rs.getTimestamp("created_at").toInstant().atOffset(ZoneOffset.UTC),
            expiresAt = rs.getTimestamp("expires_at").toInstant().atOffset(ZoneOffset.UTC),
            lastUsedAt = rs.getTimestamp("last_used_at")?.toInstant()?.atOffset(ZoneOffset.UTC),
            revokedAt = rs.getTimestamp("revoked_at")?.toInstant()?.atOffset(ZoneOffset.UTC),
        )
    }

    /** Converts a SQL scope array into a Kotlin list, treating a missing array as empty. */
    private fun scopesFrom(array: java.sql.Array?): List<String> {
        if (array == null) {
            return emptyList()
        }
        return (array.array as Array<*>).map { it.toString() }
    }

    private val userMapper = RowMapper { rs, _ ->
        StoredUser(
            id = rs.getObject("id", UUID::class.java),
            email = rs.getString("email"),
            passwordHash = rs.getString("password_hash"),
            enabled = rs.getBoolean("enabled"),
            createdAt = rs.getTimestamp("created_at").toInstant().atOffset(ZoneOffset.UTC),
            languagePreference = rs.getString("language_preference"),
        )
    }

    private val inviteMapper = RowMapper { rs, _ ->
        StoredInvite(
            id = rs.getObject("id", UUID::class.java),
            userId = rs.getObject("user_id", UUID::class.java),
            expiresAt = rs.getTimestamp("expires_at").toInstant(),
            usedAt = rs.getTimestamp("used_at")?.toInstant(),
        )
    }

    private val resetMapper = RowMapper { rs, _ ->
        StoredPasswordReset(
            id = rs.getObject("id", UUID::class.java),
            userId = rs.getObject("user_id", UUID::class.java),
            expiresAt = rs.getTimestamp("expires_at").toInstant(),
            usedAt = rs.getTimestamp("used_at")?.toInstant(),
        )
    }
}
