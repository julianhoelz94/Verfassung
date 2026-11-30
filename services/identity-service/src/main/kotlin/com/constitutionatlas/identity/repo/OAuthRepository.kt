package com.constitutionatlas.identity.repo

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.OffsetDateTime
import java.util.UUID

data class OAuthClient(val id: UUID, val name: String, val redirectUris: List<String>)

data class OAuthCode(
    val codeHash: String,
    val clientId: UUID,
    val ownerId: UUID,
    val redirectUri: String,
    val resource: String,
    val scopes: List<String>,
    val codeChallenge: String,
)

data class OAuthAccessToken(
    val ownerId: UUID,
    val clientId: UUID,
    val resource: String,
    val scopes: List<String>,
    val expiresAt: OffsetDateTime,
)
data class OAuthGrant(val clientId: UUID, val clientName: String, val redirectUris: List<String>, val expiresAt: OffsetDateTime)

@Repository
class OAuthRepository(private val jdbc: JdbcTemplate) {
    /**
     * Charges an OAuth client-registration attempt to the IP hash's time window and reports whether it fits the
     * limit.
     */
    fun reserveRegistration(ipHash: String): Boolean =
        jdbc.query(
            """
            INSERT INTO oauth_registration_limits (ip_hash, window_start, registrations) VALUES (?, NOW(), 1)
            ON CONFLICT (ip_hash) DO UPDATE SET
              window_start = CASE WHEN oauth_registration_limits.window_start <= NOW() - INTERVAL '1 hour' THEN NOW() ELSE oauth_registration_limits.window_start END,
              registrations = CASE WHEN oauth_registration_limits.window_start <= NOW() - INTERVAL '1 hour' THEN 1 ELSE oauth_registration_limits.registrations + 1 END
            WHERE oauth_registration_limits.window_start <= NOW() - INTERVAL '1 hour' OR oauth_registration_limits.registrations < 20
            RETURNING registrations
            """.trimIndent(),
            { rs, _ -> rs.getInt(1) },
            ipHash,
        ).isNotEmpty()

    /** Stores a client name and its registered redirect URIs under a new identifier. */
    fun registerClient(name: String, redirectUris: List<String>): OAuthClient {
        val id = UUID.randomUUID()
        jdbc.update { connection ->
            connection.prepareStatement("INSERT INTO oauth_clients (id, name, redirect_uris) VALUES (?, ?, ?)").apply {
                setObject(1, id)
                setString(2, name)
                setArray(3, connection.createArrayOf("text", redirectUris.toTypedArray()))
            }
        }
        return OAuthClient(id, name, redirectUris)
    }

    /** Looks up a registered OAuth client and the redirect URIs it may use. */
    fun client(id: UUID): OAuthClient? =
        jdbc.query("SELECT id, name, redirect_uris FROM oauth_clients WHERE id = ?", { rs, _ ->
            OAuthClient(rs.getObject("id", UUID::class.java), rs.getString("name"), (rs.getArray("redirect_uris").array as Array<*>).map { it.toString() })
        }, id).firstOrNull()

    /**
     * Persists an authorization code hash bound to its client, owner, redirect URI, resource, scopes and PKCE
     * challenge.
     */
    fun storeCode(code: OAuthCode, expiresAt: OffsetDateTime) {
        jdbc.update { connection ->
            connection.prepareStatement("INSERT INTO oauth_authorization_codes (code_hash, client_id, owner_id, redirect_uri, resource, scopes, code_challenge, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)").apply {
                setString(1, code.codeHash)
                setObject(2, code.clientId)
                setObject(3, code.ownerId)
                setString(4, code.redirectUri)
                setString(5, code.resource)
                setArray(6, connection.createArrayOf("text", code.scopes.toTypedArray()))
                setString(7, code.codeChallenge)
                setTimestamp(8, Timestamp.from(expiresAt.toInstant()))
            }
        }
    }

    /** Returns the authorization grant for a matching code hash while it is unused and unexpired. */
    fun validCode(hash: String): OAuthCode? =
        jdbc.query("SELECT code_hash, client_id, owner_id, redirect_uri, resource, scopes, code_challenge FROM oauth_authorization_codes WHERE code_hash = ? AND consumed_at IS NULL AND expires_at > NOW()", { rs, _ ->
            OAuthCode(rs.getString("code_hash"), rs.getObject("client_id", UUID::class.java), rs.getObject("owner_id", UUID::class.java), rs.getString("redirect_uri"), rs.getString("resource"), (rs.getArray("scopes").array as Array<*>).map { it.toString() }, rs.getString("code_challenge"))
        }, hash).firstOrNull()

    /** Marks a live authorization code consumed only once. */
    fun consumeCode(hash: String): Boolean =
        jdbc.update("UPDATE oauth_authorization_codes SET consumed_at = NOW() WHERE code_hash = ? AND consumed_at IS NULL AND expires_at > NOW()", hash) == 1

    /** Stores the access-token hash and expiry with the grant's owner, client, resource and scopes. */
    fun storeToken(hash: String, code: OAuthCode, expiresAt: OffsetDateTime) {
        jdbc.update { connection ->
            connection.prepareStatement("INSERT INTO oauth_access_tokens (token_hash, client_id, owner_id, resource, scopes, expires_at) VALUES (?, ?, ?, ?, ?, ?)").apply {
                setString(1, hash)
                setObject(2, code.clientId)
                setObject(3, code.ownerId)
                setString(4, code.resource)
                setArray(5, connection.createArrayOf("text", code.scopes.toTypedArray()))
                setTimestamp(6, Timestamp.from(expiresAt.toInstant()))
            }
        }
    }

    /** Returns the access-token grant only if its hash matches and it remains unexpired and unrevoked. */
    fun validToken(hash: String): OAuthAccessToken? =
        jdbc.query("SELECT owner_id, client_id, resource, scopes, expires_at FROM oauth_access_tokens WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > NOW()", { rs, _ ->
            OAuthAccessToken(rs.getObject("owner_id", UUID::class.java), rs.getObject("client_id", UUID::class.java), rs.getString("resource"), (rs.getArray("scopes").array as Array<*>).map { it.toString() }, rs.getTimestamp("expires_at").toInstant().atOffset(java.time.ZoneOffset.UTC))
        }, hash).firstOrNull()

    /** Marks the matching access-token hash revoked. */
    fun revokeToken(hash: String) {
        jdbc.update("UPDATE oauth_access_tokens SET revoked_at = NOW() WHERE token_hash = ? AND revoked_at IS NULL", hash)
    }

    /** Groups active access tokens by client for the owner's connected-app list. */
    fun activeGrants(ownerId: UUID): List<OAuthGrant> =
        jdbc.query(
            "SELECT c.id, c.name, c.redirect_uris, MAX(t.expires_at) AS expires_at FROM oauth_access_tokens t JOIN oauth_clients c ON c.id = t.client_id WHERE t.owner_id = ? AND t.revoked_at IS NULL AND t.expires_at > NOW() GROUP BY c.id, c.name, c.redirect_uris ORDER BY c.name, c.id",
            { rs, _ -> OAuthGrant(rs.getObject("id", UUID::class.java), rs.getString("name"), (rs.getArray("redirect_uris").array as Array<*>).map { it.toString() }, rs.getTimestamp("expires_at").toInstant().atOffset(java.time.ZoneOffset.UTC)) },
            ownerId,
        )

    /** Invalidates outstanding authorization codes and access tokens for the owner and client. */
    fun revokeGrant(ownerId: UUID, clientId: UUID) {
        jdbc.update("UPDATE oauth_authorization_codes SET consumed_at = NOW() WHERE owner_id = ? AND client_id = ? AND consumed_at IS NULL", ownerId, clientId)
        jdbc.update("UPDATE oauth_access_tokens SET revoked_at = NOW() WHERE owner_id = ? AND client_id = ? AND revoked_at IS NULL", ownerId, clientId)
    }

    /** Invalidates the owner's outstanding OAuth codes and access tokens across clients. */
    fun revokeAll(ownerId: UUID) {
        jdbc.update("UPDATE oauth_authorization_codes SET consumed_at = NOW() WHERE owner_id = ? AND consumed_at IS NULL", ownerId)
        jdbc.update("UPDATE oauth_access_tokens SET revoked_at = NOW() WHERE owner_id = ? AND revoked_at IS NULL", ownerId)
    }

    /** Removes stale OAuth records after their retention period. */
    fun purgeExpired() {
        jdbc.update("DELETE FROM oauth_authorization_codes WHERE expires_at < NOW() - INTERVAL '1 day'")
        jdbc.update("DELETE FROM oauth_access_tokens WHERE expires_at < NOW() - INTERVAL '1 day'")
        jdbc.update("DELETE FROM oauth_clients c WHERE c.created_at < NOW() - INTERVAL '30 days' AND NOT EXISTS (SELECT 1 FROM oauth_access_tokens t WHERE t.client_id = c.id) AND NOT EXISTS (SELECT 1 FROM oauth_authorization_codes a WHERE a.client_id = c.id)")
        jdbc.update("DELETE FROM oauth_registration_limits WHERE window_start < NOW() - INTERVAL '2 hours'")
    }
}
