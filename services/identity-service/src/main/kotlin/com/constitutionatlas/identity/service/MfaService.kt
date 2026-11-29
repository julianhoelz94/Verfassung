package com.constitutionatlas.identity.service

import com.constitutionatlas.identity.BadRequestException
import com.constitutionatlas.identity.ConflictException
import com.constitutionatlas.identity.client.AuthAudit
import com.constitutionatlas.identity.config.IdentityMfaProperties
import com.constitutionatlas.identity.crypto.Base32
import com.constitutionatlas.identity.crypto.SecretBox
import com.constitutionatlas.identity.crypto.Tokens
import com.constitutionatlas.identity.crypto.Totp
import com.constitutionatlas.identity.repo.IdentityRepository
import com.constitutionatlas.identity.repo.StoredMfaChallenge
import com.constitutionatlas.platform.UnauthorizedException
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.springframework.stereotype.Service
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID

@Service
class MfaService(
    private val identityRepository: IdentityRepository,
    private val mfaProperties: IdentityMfaProperties,
    private val authAudit: AuthAudit,
) {
    private val random = SecureRandom()
    private val box = SecretBox(mfaProperties.encryptionKey, random)

    /**
     * Replaces challenges for this user and purpose and returns the plaintext for a newly stored, time-limited
     * challenge.
     */
    fun createChallenge(
        userId: UUID,
        purpose: String,
        revokeTokenHash: String? = null,
    ): String {
        identityRepository.deleteChallengesForUser(userId, purpose)
        val token = Tokens.urlToken(random)
        identityRepository.insertChallenge(
            userId = userId,
            tokenHash = Tokens.sha256Hex(token),
            purpose = purpose,
            expiresAt = Instant.now().plus(mfaProperties.challengeTtl),
            revokeTokenHash = revokeTokenHash,
        )
        return token
    }

    /**
     * Resolves a challenge by token hash, checking the requested purpose and expiry and discarding invalid
     * matches.
     */
    fun requireChallenge(token: String, purpose: String): StoredMfaChallenge {
        val challenge =
            identityRepository.findChallengeByTokenHash(Tokens.sha256Hex(token.trim()))
                ?: throw UnauthorizedException("Invalid credentials")
        if (challenge.purpose != purpose || challenge.expiresAt.isBefore(Instant.now())) {
            identityRepository.deleteChallenge(challenge.id)
            throw UnauthorizedException("Invalid credentials")
        }
        return challenge
    }

    /** Checks a submitted authenticator code against the user's decrypted TOTP secret. */
    fun verifyEnrolledTotp(userId: UUID, code: String): Boolean {
        val cipher = identityRepository.findMfaSecretCipher(userId) ?: return false
        return Totp.matches(box.decrypt(cipher), code)
    }

    /** Normalizes and atomically consumes a matching recovery code and audits a successful use. */
    fun useRecoveryCode(
        userId: UUID,
        recoveryCode: String,
        clientIp: String,
        userAgent: String?,
        email: String,
    ): Boolean {
        val hash = Tokens.sha256Hex(normalizeRecovery(recoveryCode))
        if (!identityRepository.consumeRecoveryCode(userId, hash)) return false
        authAudit.recordMfaChange(userId, email, clientIp, userAgent, mapOf("kind" to "recovery_used"))
        return true
    }

    /**
     * Creates or resumes an enrollment challenge and returns its pending TOTP secret. An existing confirmed
     * enrollment cannot be replaced here.
     */
    fun startEnroll(userId: UUID, existingChallengeToken: String?): Pair<String, String> {
        if (identityRepository.mfaEnabled(userId)) {
            throw ConflictException("MFA is already enrolled")
        }
        val (challenge, token) =
            if (existingChallengeToken.isNullOrBlank()) {
                val issued = createChallenge(userId, "enroll")
                identityRepository.findChallengeByTokenHash(Tokens.sha256Hex(issued))!! to issued
            } else {
                requireChallenge(existingChallengeToken, "enroll") to existingChallengeToken
            }
        val pending = challenge.pendingSecretCipher
        if (!pending.isNullOrBlank()) {
            return box.decrypt(pending) to token
        }
        val secretBytes = ByteArray(20)
        random.nextBytes(secretBytes)
        val secret = Base32.encode(secretBytes)
        identityRepository.setChallengePendingSecret(challenge.id, box.encrypt(secret))
        return secret to token
    }

    /** Decrypts the pending secret or rejects a challenge whose enrollment has not started. */
    fun pendingSecret(challenge: StoredMfaChallenge): String {
        val cipher = challenge.pendingSecretCipher ?: throw BadRequestException("MFA enrollment has not started")
        return box.decrypt(cipher)
    }

    /** Stores the confirmed authenticator secret encrypted and issues a replacement recovery-code set. */
    fun enrollConfirmed(userId: UUID, secret: String): List<String> {
        identityRepository.upsertMfaSecret(userId, box.encrypt(secret))
        return replaceRecoveryCodes(userId)
    }

    /** Installs the configured seed authenticator only when the account lacks a TOTP enrollment. */
    fun ensureSeedTotp(userId: UUID, secretBase32: String) {
        if (identityRepository.mfaEnabled(userId)) {
            return
        }
        identityRepository.upsertMfaSecret(userId, box.encrypt(secretBase32.trim().uppercase()))
    }

    /** Replaces all recovery codes with ten new codes, storing hashes and returning the formatted plaintexts. */
    fun replaceRecoveryCodes(userId: UUID): List<String> {
        identityRepository.deleteRecoveryCodes(userId)
        val codes = (1..10).map { newRecoveryCode() }
        codes.forEach { code -> identityRepository.insertRecoveryCode(userId, Tokens.sha256Hex(code)) }
        return codes.map(::formatRecovery)
    }

    /** Removes TOTP enrollment, outstanding MFA challenges and session-level MFA evidence. */
    fun revoke(userId: UUID) {
        identityRepository.deleteMfa(userId)
        identityRepository.deleteChallengesForUser(userId)
        identityRepository.clearSessionMfa(userId)
    }

    /** Builds an authenticator enrollment URI for the account using the configured issuer. */
    fun otpauthUrl(email: String, secret: String): String =
        Totp.otpauthUrl(mfaProperties.issuer, email, secret)

    /** Renders the enrollment URI as an SVG QR code encoded in a data URL. */
    fun qrDataUrl(email: String, secret: String): String {
        val matrix = QRCodeWriter().encode(otpauthUrl(email, secret), BarcodeFormat.QR_CODE, 1, 1)
        val cells = buildString {
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    if (matrix.get(x, y)) append("<rect x=\"$x\" y=\"$y\" width=\"1\" height=\"1\"/>")
                }
            }
        }
        val svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ${matrix.width} ${matrix.height}\" width=\"208\" height=\"208\" shape-rendering=\"crispEdges\"><rect width=\"${matrix.width}\" height=\"${matrix.height}\" fill=\"white\"/><g fill=\"black\">$cells</g></svg>"
        return "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(svg.toByteArray(Charsets.UTF_8))
    }

    /** Hashes a presented MFA token for comparison with persisted credentials. */
    fun hashToken(value: String): String = Tokens.sha256Hex(value)

    /** Draws a random 20-character recovery code from the unambiguous alphabet. */
    private fun newRecoveryCode(): String {
        val alphabet = "abcdefghijkmnpqrstuvwxyz23456789"
        val chars = CharArray(20) { alphabet[random.nextInt(alphabet.length)] }
        return String(chars)
    }

    /** Groups the recovery code into blocks of five for display. */
    private fun formatRecovery(code: String): String = code.chunked(5).joinToString("-")

    /** Lowercases the recovery code and removes spaces and separators before hashing. */
    private fun normalizeRecovery(code: String): String =
        code.lowercase().replace("-", "").replace(" ", "")
}
