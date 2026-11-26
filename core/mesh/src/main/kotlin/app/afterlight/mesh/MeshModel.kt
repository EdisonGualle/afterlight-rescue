package app.afterlight.mesh

import app.afterlight.protocol.Envelope
import app.afterlight.protocol.EnvelopeHeader
import java.util.UUID

/** Delivery states of a message this device created. Never claim more than the state proves. */
enum class DeliveryState {
    /** Persisted on this device. */
    SAVED,

    /** A neighbouring device confirmed it stored the message (hop-level receipt only). */
    RECEIVED_BY_NODE,

    /** A signed ACK from a trusted rescuer key came back. */
    RECEIVED_BY_RESCUER,

    /** Expired before a rescuer ACK arrived. */
    EXPIRED,
}

data class DeliveryEvent(val state: DeliveryState, val atMillis: Long, val via: String?)

data class DeliveryRecord(val messageId: UUID, val events: List<DeliveryEvent>) {
    val state: DeliveryState get() = events.last().state

    fun reached(state: DeliveryState): Boolean = events.any { it.state == state }
}

/** A message held by this node, either created here ([own]) or received from a peer. */
data class StoredMessage(
    val header: EnvelopeHeader,
    val envelope: Envelope,
    val receivedAtMillis: Long,
    val receivedFrom: String?,
    val own: Boolean,
) {
    val id: UUID get() = header.id
}

/** What a node advertises during a sync session: ids only, never content. */
data class InventoryEntry(val id: UUID, val expiresAtMillis: Long)

data class MeshLimits(
    val maxStoredMessages: Int = 500,
    val maxMessagesPerOrigin: Int = 20,
    val maxBatchSize: Int = 50,
    /** New messages accepted from one peer within [peerWindowMillis]; origin pseudonyms are easy to rotate, peers less so. */
    val maxAcceptedPerPeer: Int = 100,
    val peerWindowMillis: Long = 60 * 60 * 1000L,
)

enum class MeshRejection { INVALID, RATE_LIMITED }

data class ReceiveOutcome(
    /** Ids this node now holds or already held; returned to the sender as hop-level receipts. */
    val receipts: List<UUID>,
    val accepted: Int,
    val duplicates: Int,
    val rejected: Map<String, Int>,
    /** SOS messages stored for the first time in this call. The app creates a sighting for each. */
    val newSos: List<StoredMessage> = emptyList(),
)

/** Lower-case hex used as a stable map key for byte-array identifiers. */
internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
