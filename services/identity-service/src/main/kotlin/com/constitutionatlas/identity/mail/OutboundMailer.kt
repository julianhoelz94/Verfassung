package com.constitutionatlas.identity.mail

interface OutboundMailer {
    val enabled: Boolean

    /** Sends a password-reset link for the supplied account token. */
    fun sendPasswordReset(to: String, token: String)

    /** Sends an invitation link that lets the recipient activate the account. */
    fun sendInvite(to: String, token: String)

    /** Sends a confirmation link for a pending self-registration. */
    fun sendRegistration(to: String, token: String)

    /** Sends a test message to verify the deployment's mail configuration. */
    fun sendTest(to: String)
}
