package com.constitutionatlas.identity.mail

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object MailLinks {
    /** Builds the public password-reset URL containing the supplied token. */
    fun reset(publicBaseUrl: String, token: String): String = page(publicBaseUrl, "reset", token)

    /** Builds the public invitation acceptance URL containing the supplied token. */
    fun invite(publicBaseUrl: String, token: String): String = page(publicBaseUrl, "invite", token)

    /** Builds the public email-confirmation URL for a registration token. */
    fun registration(publicBaseUrl: String, token: String): String = page(publicBaseUrl, "register/confirm", token)

    /** Joins the public base URL and account path, percent-encoding the token as a query parameter. */
    private fun page(publicBaseUrl: String, path: String, token: String): String {
        val base = publicBaseUrl.trim().trimEnd('/')
        val encoded = URLEncoder.encode(token, StandardCharsets.UTF_8).replace("+", "%20")
        return "$base/$path?token=$encoded"
    }
}
