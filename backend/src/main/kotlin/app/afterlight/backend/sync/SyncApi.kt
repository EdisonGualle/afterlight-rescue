package app.afterlight.backend.sync

import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** One envelope as uploaded by a device. Binary fields are standard Base64. */
data class EnvelopeDto(
    @field:NotBlank @field:Size(max = 512)
    val headerBytes: String,
    @field:Size(max = 22_000)
    val encryptedPayload: String,
    @field:NotBlank @field:Size(max = 128)
    val signature: String,
    @field:Min(0) @field:Max(255)
    val hopCount: Int,
)

data class SyncRequest(
    @field:NotEmpty @field:Size(max = 100)
    val envelopes: List<@Valid EnvelopeDto>,
)

enum class SyncStatus { ACCEPTED, DUPLICATE, REJECTED }

/** Per-envelope outcome. [index] matches the position in the request. */
data class SyncResult(
    val index: Int,
    val messageId: String?,
    val status: SyncStatus,
    val reason: String? = null,
)

data class SyncResponse(val results: List<SyncResult>)

@RestController
@Validated
@RequestMapping("/api/v1/sync")
class SyncController(private val syncService: SyncService) {

    /** Idempotent: uploading the same envelope again returns DUPLICATE and changes nothing. */
    @PostMapping("/messages")
    fun upload(@Valid @RequestBody request: SyncRequest): SyncResponse =
        SyncResponse(syncService.ingest(request.envelopes))
}
