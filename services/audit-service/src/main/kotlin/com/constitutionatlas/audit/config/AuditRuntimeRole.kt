package com.constitutionatlas.audit.config

import org.flywaydb.core.api.callback.Callback
import org.flywaydb.core.api.callback.Context
import org.flywaydb.core.api.callback.Event
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.sql.Connection

@Configuration
class AuditRuntimeRole {
    /**
     * Creates the Flyway callback for the audit database login. With [preprovisioned] enabled, the
     * connection must use the existing `audit_runtime` login. That login requires a password.
     */
    @Bean
    fun auditRuntimeRoleCallback(
        @Value("\${AUDIT_RUNTIME_PASSWORD:}") password: String,
        @Value("\${spring.datasource.username:}") username: String,
        @Value("\${AUDIT_RUNTIME_ROLE_PREPROVISIONED:false}") preprovisioned: Boolean,
    ): Callback {
        require(!preprovisioned || username == "audit_runtime") { "A preprovisioned Audit connection must use audit_runtime" }
        require(username != "audit_runtime" || password.isNotBlank()) { "AUDIT_RUNTIME_PASSWORD is required for the audit runtime role" }
        return object : Callback {
            /** Selects the pre-migration event only when a runtime password has been supplied. */
            override fun supports(event: Event, context: Context?): Boolean = event == Event.BEFORE_MIGRATE && password.isNotBlank()

            /** Allows Flyway to configure the role within a transaction. */
            override fun canHandleInTransaction(event: Event, context: Context?): Boolean = true

            /** Returns the name Flyway uses to identify the audit role callback. */
            override fun getCallbackName(): String = "configure-audit-runtime-role"

            /**
             * Verifies the existing login in preprovisioned deployments. Otherwise, creates the role if
             * needed and configures its password and restricted privileges.
             */
            override fun handle(event: Event, context: Context?) {
                val connection = requireNotNull(context).connection
                if (preprovisioned) {
                    verifyPreprovisionedRole(connection)
                    return
                }
                connection.createStatement().use { statement ->
                    statement.execute("DO $$ BEGIN IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'audit_runtime') THEN CREATE ROLE audit_runtime NOLOGIN; END IF; END $$")
                }
                // Let PostgreSQL quote the secret; never interpolate unescaped input
                // into SQL or put a changing password in a versioned migration.
                val quoted = connection.prepareStatement("SELECT quote_literal(?)").use { statement ->
                    statement.setString(1, password)
                    statement.executeQuery().use { result ->
                        result.next()
                        result.getString(1)
                    }
                }
                connection.createStatement().use { statement ->
                    statement.execute("ALTER ROLE audit_runtime LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS PASSWORD $quoted")
                }
            }
        }
    }

    /**
     * Requires a login-enabled `audit_runtime` role with restricted privileges, no role memberships,
     * and no databases owned by the role.
     */
    private fun verifyPreprovisionedRole(connection: Connection) {
        val sql = """
            SELECT 1 FROM pg_roles r
            WHERE r.rolname = 'audit_runtime' AND r.rolcanlogin
              AND NOT (r.rolsuper OR r.rolcreatedb OR r.rolcreaterole OR r.rolinherit OR r.rolreplication OR r.rolbypassrls)
              AND NOT EXISTS (SELECT 1 FROM pg_auth_members WHERE member = r.oid)
              AND NOT EXISTS (SELECT 1 FROM pg_database WHERE datdba = r.oid)
        """.trimIndent()
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { result ->
                check(result.next()) { "Provision the restricted audit_runtime login before migrating Audit" }
            }
        }
    }
}
