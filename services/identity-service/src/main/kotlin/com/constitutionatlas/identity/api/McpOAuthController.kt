package com.constitutionatlas.identity.api

import com.constitutionatlas.identity.BadRequestException
import com.constitutionatlas.identity.repo.OAuthGrant
import com.constitutionatlas.identity.service.McpOAuthService
import com.constitutionatlas.platform.UnauthorizedException
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

data class OAuthRegistrationRequest(val client_name: String, val redirect_uris: List<String>, val token_endpoint_auth_method: String = "none")
data class OAuthApprovalRequest(
    val client_id: String,
    val redirect_uri: String,
    val resource: String,
    val response_type: String,
    val code_challenge: String,
    val code_challenge_method: String,
    val scope: String,
    val state: String? = null,
)

@RestController
class McpOAuthController(private val oauth: McpOAuthService) {
    /**
     * Publishes the OAuth issuer, endpoints, scopes and supported authorization code flow for MCP client
     * discovery.
     */
    @GetMapping("/.well-known/oauth-authorization-server")
    fun metadata(): Map<String, Any> = mapOf(
        "issuer" to oauth.issuer,
        "authorization_endpoint" to "${oauth.issuer}/oauth/authorize",
        "token_endpoint" to "${oauth.issuer}/oauth/token",
        "registration_endpoint" to "${oauth.issuer}/oauth/register",
        "revocation_endpoint" to "${oauth.issuer}/oauth/revoke",
        "response_types_supported" to listOf("code"),
        "grant_types_supported" to listOf("authorization_code"),
        "code_challenge_methods_supported" to listOf("S256"),
        "token_endpoint_auth_methods_supported" to listOf("none"),
        "scopes_supported" to listOf("mcp:read", "ingestion:import"),
    )

    /**
     * Registers a public OAuth client and its redirect URIs. Clients must request the token endpoint
     * authentication method `none`.
     */
    @PostMapping("/oauth/register")
    fun register(@RequestBody request: OAuthRegistrationRequest, servletRequest: HttpServletRequest): ResponseEntity<Map<String, Any>> {
        if (request.token_endpoint_auth_method != "none") return ResponseEntity.badRequest().body(mapOf("error" to "invalid_client_metadata"))
        val client = oauth.register(request.client_name, request.redirect_uris, clientIp(servletRequest))
        return ResponseEntity.status(HttpStatus.CREATED).body(
            mapOf(
                "client_id" to client.id.toString(),
                "client_name" to client.name,
                "redirect_uris" to client.redirectUris,
                "token_endpoint_auth_method" to "none",
            ),
        )
    }

    /**
     * Returns the client name for the consent screen after validating the requested redirect URI and MCP
     * resource.
     */
    @GetMapping("/oauth/clients/{id}")
    fun client(@PathVariable id: String, @RequestParam redirect_uri: String, @RequestParam resource: String): Map<String, Any> {
        val client = oauth.client(id, redirect_uri, resource)
        return mapOf("client_name" to client.name, "redirect_uri" to redirect_uri)
    }

    /**
     * Approves the requested scopes for the signed-in user and returns a redirect URI carrying the
     * authorization code and any supplied state.
     */
    @PostMapping("/oauth/approve")
    fun approve(@RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?, @RequestBody request: OAuthApprovalRequest): Map<String, String> =
        mapOf("redirect_uri" to oauth.authorize(authorization, request.client_id, request.redirect_uri, request.resource, request.response_type, request.code_challenge, request.code_challenge_method, request.scope, request.state))

    /**
     * Exchanges an authorization code and PKCE verifier for an MCP access token. Responses disable
     * caching and distinguish an invalid request from an invalid grant.
     */
    @PostMapping("/oauth/token", consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE])
    fun token(
        @RequestParam grant_type: String,
        @RequestParam code: String,
        @RequestParam client_id: String,
        @RequestParam redirect_uri: String,
        @RequestParam code_verifier: String,
        @RequestParam resource: String,
    ): ResponseEntity<Any> =
        try {
            ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(oauth.redeem(grant_type, code, client_id, redirect_uri, code_verifier, resource))
        } catch (_: BadRequestException) {
            ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(mapOf("error" to "invalid_request"))
        } catch (_: UnauthorizedException) {
            ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(mapOf("error" to "invalid_grant"))
        }

    /** Submits an MCP access token for revocation and returns an empty, non-cacheable response. */
    @PostMapping("/oauth/revoke", consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE])
    fun revoke(@RequestParam token: String): ResponseEntity<Void> {
        oauth.revoke(token)
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).build()
    }

    /** Lists the MCP client grants belonging to the signed-in user. */
    @GetMapping("/oauth/grants")
    fun grants(@RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?): List<OAuthGrant> = oauth.grants(authorization)

    /** Revokes the signed-in user's grant for [clientId] and returns HTTP 204. */
    @DeleteMapping("/oauth/grants/{clientId}")
    fun revokeGrant(@RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?, @PathVariable clientId: UUID): ResponseEntity<Void> {
        oauth.revokeGrant(authorization, clientId)
        return ResponseEntity.noContent().build()
    }
}
