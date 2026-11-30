package com.constitutionatlas.content.repo

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

data class OrderedPublishReceipt(val versionId: UUID, val requestHash: String, val generation: Long)

@Repository
class OrderedPublishReceiptRepository(private val jdbc: JdbcTemplate) {
    /** Looks up the stored publication receipt by attempt ID. */
    fun find(attempt: UUID): OrderedPublishReceipt? = jdbc.query("SELECT version_id, request_hash, generation FROM ordered_publish_receipts WHERE attempt_id = ?", { rs, _ -> OrderedPublishReceipt(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getLong(3)) }, attempt).firstOrNull()

    /** Reads the receipt that seals the target snapshot, if one exists. */
    fun forVersion(version: UUID): UUID? = jdbc.query("SELECT attempt_id FROM ordered_publish_receipts WHERE version_id = ?", { rs, _ -> rs.getObject(1, UUID::class.java) }, version).firstOrNull()

    /** Records the attempt ID, version, request hash and generation used to seal a snapshot. */
    fun insert(attempt: UUID, version: UUID, hash: String, generation: Long) {
        jdbc.update("INSERT INTO ordered_publish_receipts(attempt_id, version_id, request_hash, generation) VALUES (?, ?, ?, ?)", attempt, version, hash, generation)
    }
}
