package com.constitutionatlas.editor.client

import com.constitutionatlas.editor.DownstreamException
import com.constitutionatlas.editor.api.ChangeRecordRequest
import com.constitutionatlas.platform.DiffItem
import com.constitutionatlas.platform.timedRestClient
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import java.util.UUID

@JsonIgnoreProperties(ignoreUnknown = true)
data class LinkedAmendment(
    val id: UUID,
    val constitutionId: UUID,
    val status: String,
    val title: String,
    val comment: String = "",
    val documents: List<ChangeRecordDocumentDto> = emptyList(),
    val sourceVersionId: UUID? = null,
    val targetVersionId: UUID? = null,
    val changes: List<LinkedAmendmentChange> = emptyList(),
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class LinkedAmendmentChange(
    val id: UUID? = null,
    val sourceChangeId: UUID? = null,
    val changeType: String,
    val beforeRef: LinkedUnitRef? = null,
    val afterRef: LinkedUnitRef? = null,
    val pendingAfterLogicalId: UUID? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class LinkedUnitRef(val logicalId: UUID)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ChangeRecordDocumentDto(val url: String? = null, val fileId: String? = null, val label: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class AmendmentDiffReviewSnapshot(val revisionId: UUID, val candidates: List<DiffItem>)

data class AmendmentDiffDecisionRequest(
    val expectedRevisionId: UUID,
    val key: String,
    val fingerprint: String,
    val status: String,
    val linkedChangeIds: List<UUID> = emptyList(),
    val exclusionReason: String? = null,
    val reviewerAcknowledged: Boolean = false,
)

interface AmendmentClient {
    /** Looks up the amendment record used by the editor's publication workflow. */
    fun getAmendment(id: UUID, authorization: String?): LinkedAmendment?

    /** Creates a change record for the constitution under the caller's authorization. */
    fun createAmendment(constitutionId: UUID, record: ChangeRecordRequest, authorization: String?): LinkedAmendment

    /** Requests review status recalculation for the specified legal version. */
    fun refreshReviewStatus(constitutionId: UUID, legalVersionId: UUID, authorization: String?)

    /** Binds the amendment to its source and target version IDs. */
    fun linkTarget(
        amendmentId: UUID,
        sourceVersionId: UUID,
        targetVersionId: UUID,
        authorization: String?,
    )

    /** Publishes the linked change record in Amendment. */
    fun publishAmendment(amendmentId: UUID, authorization: String?)

    /** Reads amendment diff review when the client supports it. */
    fun diffReview(amendmentId: UUID, authorization: String?): AmendmentDiffReviewSnapshot? = null

    /** Submits an amendment diff decision when the client supports review writes. */
    fun decideDiff(amendmentId: UUID, decision: AmendmentDiffDecisionRequest, authorization: String?) {}
}

class RestAmendmentClient(
    amendmentUrl: String,
) : AmendmentClient {
    private val client: RestClient = timedRestClient(amendmentUrl)

    /** Reads an amendment over HTTP and treats a missing record as null. */
    override fun getAmendment(id: UUID, authorization: String?): LinkedAmendment? =
        try {
            val request = client.get().uri("/amendments/{id}", id)
            authorize(request, authorization)
            request.retrieve().body(LinkedAmendment::class.java)
        } catch (ex: RestClientResponseException) {
            if (ex.statusCode == HttpStatus.NOT_FOUND) {
                null
            } else {
                throw DownstreamException("amendment lookup failed", ex)
            }
        } catch (ex: RestClientException) {
            throw DownstreamException("amendment lookup failed", ex)
        }

    /** Posts the change record and requires Amendment to return the created record. */
    override fun createAmendment(constitutionId: UUID, record: ChangeRecordRequest, authorization: String?): LinkedAmendment =
        try {
            val request = client.post().uri("/constitutions/{id}/amendments", constitutionId)
                .contentType(MediaType.APPLICATION_JSON)
            authorize(request, authorization)
            request.body(record).retrieve().body(LinkedAmendment::class.java)
                ?: throw DownstreamException("amendment create returned no body")
        } catch (ex: RestClientException) {
            throw DownstreamException("amendment create failed", ex)
        }

    /** Sends the legal version ID to Amendment to refresh its review status. */
    override fun refreshReviewStatus(constitutionId: UUID, legalVersionId: UUID, authorization: String?) {
        try {
            val request = client.post().uri("/constitutions/{id}/amendments/refresh-review-status", constitutionId)
                .contentType(MediaType.APPLICATION_JSON)
            authorize(request, authorization)
            request.body(mapOf("legalVersionId" to legalVersionId)).retrieve().toBodilessEntity()
        } catch (ex: RestClientException) {
            throw DownstreamException("amendment refresh-review-status failed", ex)
        }
    }

    /** Sends both version IDs to Amendment to link the successor to its source. */
    override fun linkTarget(
        amendmentId: UUID,
        sourceVersionId: UUID,
        targetVersionId: UUID,
        authorization: String?,
    ) {
        try {
            val request = client.post()
                .uri("/amendments/{id}/link-target", amendmentId)
                .contentType(MediaType.APPLICATION_JSON)
            authorize(request, authorization)
            request
                .body(
                    mapOf(
                        "sourceVersionId" to sourceVersionId,
                        "targetVersionId" to targetVersionId,
                    ),
                )
                .retrieve()
                .toBodilessEntity()
        } catch (ex: RestClientException) {
            throw DownstreamException("amendment link-target failed", ex)
        }
    }

    /** Requests publication and propagates a downstream failure to the editor. */
    override fun publishAmendment(amendmentId: UUID, authorization: String?) {
        try {
            val request = client.post().uri("/amendments/{id}/publish", amendmentId)
            authorize(request, authorization)
            request.retrieve().toBodilessEntity()
        } catch (ex: RestClientException) {
            throw DownstreamException("amendment publish failed", ex)
        }
    }

    /** Fetches the published-side review candidates for transferring editor decisions. */
    override fun diffReview(amendmentId: UUID, authorization: String?): AmendmentDiffReviewSnapshot? = try {
        val request = client.get().uri("/amendments/{id}/diff-review", amendmentId)
        authorize(request, authorization)
        request.retrieve().body(AmendmentDiffReviewSnapshot::class.java)
    } catch (ex: RestClientException) {
        throw DownstreamException("amendment diff review failed", ex)
    }

    /** Posts the mapped decision to the amendment's diff review. */
    override fun decideDiff(amendmentId: UUID, decision: AmendmentDiffDecisionRequest, authorization: String?) {
        try {
            val request = client.post().uri("/amendments/{id}/diff-review/decisions", amendmentId).contentType(MediaType.APPLICATION_JSON)
            authorize(request, authorization)
            request.body(decision).retrieve().toBodilessEntity()
        } catch (ex: RestClientException) {
            throw DownstreamException("amendment diff decision failed", ex)
        }
    }

    /** Forwards the caller's Authorization header when supplied. */
    private fun authorize(spec: RestClient.RequestHeadersSpec<*>, authorization: String?) {
        if (!authorization.isNullOrBlank()) {
            spec.header("Authorization", authorization)
        }
    }
}

@Configuration
class AmendmentClientConfig {
    /** Creates the HTTP client for the configured Amendment endpoint. */
    @Bean
    @ConditionalOnMissingBean(AmendmentClient::class)
    fun amendmentClient(
        @Value("\${amendment.api.url}") amendmentUrl: String,
    ): AmendmentClient = RestAmendmentClient(amendmentUrl)
}
