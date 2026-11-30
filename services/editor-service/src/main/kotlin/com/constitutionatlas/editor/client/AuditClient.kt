package com.constitutionatlas.editor.client

import com.constitutionatlas.platform.Actor
import java.util.UUID

interface AuditClient {
    /** Records an attributed editorial action against its domain entity. */
    fun record(actor: Actor, action: String, entityType: String, entityId: UUID, payload: Map<String, Any?> = emptyMap())
}
