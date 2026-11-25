package app.afterlight.mesh

import app.afterlight.protocol.Envelope
import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.MessageType
import app.afterlight.protocol.ValidationResult
import java.util.UUID

/**
 * Store-carry-forward engine for one device (mesh-network spec R1, R3–R6).
 *
 * A sync session between two nodes is: exchange [inventory], ask for [missingFrom], send
 * [envelopesFor], [receive], then return receipts with [onReceipts]. [MeshSync.encounter] runs
 * that sequence in memory; the radio transport runs the same steps over Nearby Connections.
 *
 * ACK handling ("vaccine"): a relay carries any validly signed ACK, but only an ACK signed by a key
 * in [trustedRescuerKeys] stops forwarding of the acknowledged SOS or marks an own message as
 * [DeliveryState.RECEIVED_BY_RESCUER]. A forged ACK therefore cannot suppress a real SOS on nodes
 * that trust the rescuer.
 *
 * Not thread-safe: the caller serializes access (one coroutine or one lock per node).
 */
class MeshNode(
    val name: String,
    private val validator: EnvelopeValidator,
    private val store: MessageStore = InMemoryMessageStore(),
    trustedRescuerKeys: Collection<ByteArray> = emptyList(),
    /** Recipient key ids this node can decrypt, i.e. SOS messages addressed to it. */
    ownRecipientKeyIds: Collection<ByteArray> = emptyList(),
    private val limits: MeshLimits = MeshLimits(),
) {
    private val trustedKeys = trustedRescuerKeys.map { it.toHex() }.toSet()
    private val recipientIds = ownRecipientKeyIds.map { it.toHex() }.toSet()

    /** Stores a message created on this device. Rejects it if it would not pass a peer's checks. */
    fun originate(envelope: Envelope, nowMillis: Long): UUID {
        val header = when (val result = validator.validate(envelope, nowMillis)) {
            is ValidationResult.Valid -> result.header
            is ValidationResult.Invalid -> throw IllegalArgumentException("own message is invalid: ${result.reason}")
        }
        store.put(StoredMessage(header, envelope, nowMillis, receivedFrom = null, own = true))
        store.markSeen(header.id, header.expiresAtMillis)
        if (header.type == MessageType.ACK) {
            applyAck(header.ackFor!!, header.senderSigningKey, header.expiresAtMillis, nowMillis, via = null)
        } else {
            store.putDelivery(DeliveryRecord(header.id, listOf(DeliveryEvent(DeliveryState.SAVED, nowMillis, via = null))))
        }
        return header.id
    }

    /** Ids this node is willing to forward right now. */
    fun inventory(nowMillis: Long): List<InventoryEntry> =
        forwardable(nowMillis).map { InventoryEntry(it.id, it.header.expiresAtMillis) }

    /** Ids from a peer's inventory that this node has never seen and that are still valid. */
    fun missingFrom(remote: List<InventoryEntry>, nowMillis: Long): List<UUID> =
        remote.asSequence()
            .filter { it.expiresAtMillis > nowMillis && !store.isSeen(it.id) && !store.isCured(it.id) }
            .map { it.id }
            .distinct()
            .take(limits.maxBatchSize)
            .toList()

    /** Envelopes to send for [ids], with hopCount incremented. ACKs first, then priority, then newest. */
    fun envelopesFor(ids: Collection<UUID>, nowMillis: Long): List<Envelope> {
        val wanted = ids.toSet()
        return forwardable(nowMillis)
            .filter { it.id in wanted }
            .sortedWith(
                compareByDescending<StoredMessage> { it.header.type == MessageType.ACK }
                    .thenByDescending { it.header.priority.code }
                    .thenByDescending { it.header.createdAtMillis },
            )
            .take(limits.maxBatchSize)
            .map { it.envelope.withHopCount(it.envelope.hopCount + 1) }
    }

    fun receive(envelopes: List<Envelope>, from: String, nowMillis: Long): ReceiveOutcome {
        val receipts = mutableListOf<UUID>()
        val rejected = mutableMapOf<String, Int>()
        var accepted = 0
        var duplicates = 0

        for (envelope in envelopes) {
            val header = when (val result = validator.validate(envelope, nowMillis)) {
                is ValidationResult.Valid -> result.header
                is ValidationResult.Invalid -> {
                    rejected.merge(result.reason.name, 1, Int::plus)
                    continue
                }
            }
            if (store.isSeen(header.id)) {
                duplicates++
                receipts += header.id
                continue
            }
            val origin = header.originPseudonym.toHex()
            val fromSameOrigin = store.all().count { !it.own && it.header.originPseudonym.toHex() == origin }
            if (fromSameOrigin >= limits.maxMessagesPerOrigin) {
                rejected.merge(MeshRejection.RATE_LIMITED.name, 1, Int::plus)
                continue
            }

            store.markSeen(header.id, header.expiresAtMillis)
            receipts += header.id
            accepted++

            if (header.type == MessageType.SOS && store.isCured(header.id)) continue
            store.put(StoredMessage(header, envelope, nowMillis, receivedFrom = from, own = false))
            if (header.type == MessageType.ACK) {
                applyAck(header.ackFor!!, header.senderSigningKey, header.expiresAtMillis, nowMillis, via = from)
            }
        }
        enforceStorageCap(nowMillis)
        return ReceiveOutcome(receipts, accepted, duplicates, rejected)
    }

    /** Hop-level receipts from [peer]: own messages move from SAVED to RECEIVED_BY_NODE. */
    fun onReceipts(ids: Collection<UUID>, peer: String, nowMillis: Long) {
        for (id in ids) {
            val record = store.delivery(id) ?: continue
            if (record.state == DeliveryState.SAVED) {
                store.putDelivery(record.copy(events = record.events + DeliveryEvent(DeliveryState.RECEIVED_BY_NODE, nowMillis, peer)))
            }
        }
    }

    /** Removes expired messages and marks own unacknowledged messages as expired. */
    fun purgeExpired(nowMillis: Long) {
        for (message in store.all()) {
            if (message.header.expiresAtMillis <= nowMillis) store.remove(message.id)
        }
        for (record in store.deliveries()) {
            val expired = store.get(record.messageId) == null && !record.reached(DeliveryState.RECEIVED_BY_RESCUER)
            if (expired && record.state != DeliveryState.EXPIRED) {
                store.putDelivery(record.copy(events = record.events + DeliveryEvent(DeliveryState.EXPIRED, nowMillis, null)))
            }
        }
        store.forgetSeenExpiredBefore(nowMillis)
    }

    fun deliveryOf(id: UUID): DeliveryRecord? = store.delivery(id)

    fun deliveries(): List<DeliveryRecord> = store.deliveries()

    fun stored(): List<StoredMessage> = store.all()

    /** SOS messages addressed to one of this node's recipient keys, newest first. */
    fun sosForMe(): List<StoredMessage> = store.all()
        .filter { it.header.type == MessageType.SOS && it.header.recipientKeyId.toHex() in recipientIds }
        .sortedByDescending { it.receivedAtMillis }

    fun isAcknowledged(sosId: UUID): Boolean = store.isCured(sosId)

    private fun forwardable(nowMillis: Long): List<StoredMessage> = store.all().filter { message ->
        val header = message.header
        header.expiresAtMillis > nowMillis &&
            message.envelope.hopCount < header.maxHops &&
            !(header.type == MessageType.SOS && store.isCured(header.id))
    }

    private fun applyAck(sosId: UUID, signerKey: ByteArray, expiresAtMillis: Long, nowMillis: Long, via: String?) {
        if (signerKey.toHex() !in trustedKeys) return
        store.markCured(sosId, expiresAtMillis)
        val sos = store.get(sosId)
        // Relays drop the cured SOS. Its recipient keeps it so the rescuer inbox still shows it;
        // forwarding stops anyway because cured SOS messages are excluded from the inventory.
        val addressedToMe = sos != null && sos.header.recipientKeyId.toHex() in recipientIds
        if (sos != null && !sos.own && !addressedToMe) store.remove(sosId)
        val record = store.delivery(sosId) ?: return
        if (!record.reached(DeliveryState.RECEIVED_BY_RESCUER)) {
            store.putDelivery(record.copy(events = record.events + DeliveryEvent(DeliveryState.RECEIVED_BY_RESCUER, nowMillis, via)))
        }
    }

    /** Evicts expired first, then lowest priority and oldest. Never evicts own unexpired messages. */
    private fun enforceStorageCap(nowMillis: Long) {
        val all = store.all()
        var excess = all.size - limits.maxStoredMessages
        if (excess <= 0) return
        val candidates = all
            .filter { !it.own || it.header.expiresAtMillis <= nowMillis }
            .sortedWith(
                compareByDescending<StoredMessage> { it.header.expiresAtMillis <= nowMillis }
                    .thenBy { it.header.priority.code }
                    .thenBy { it.header.createdAtMillis },
            )
        for (candidate in candidates) {
            if (excess <= 0) break
            store.remove(candidate.id)
            excess--
        }
    }
}

data class EncounterResult(val sentByA: Int, val sentByB: Int)

/** Runs one complete sync session between two nodes in memory. */
object MeshSync {
    fun encounter(a: MeshNode, b: MeshNode, nowMillis: Long): EncounterResult {
        val wantedByA = a.missingFrom(b.inventory(nowMillis), nowMillis)
        val wantedByB = b.missingFrom(a.inventory(nowMillis), nowMillis)
        val toA = b.envelopesFor(wantedByA, nowMillis)
        val toB = a.envelopesFor(wantedByB, nowMillis)
        val outcomeA = a.receive(toA, b.name, nowMillis)
        val outcomeB = b.receive(toB, a.name, nowMillis)
        b.onReceipts(outcomeA.receipts, a.name, nowMillis)
        a.onReceipts(outcomeB.receipts, b.name, nowMillis)
        return EncounterResult(sentByA = toB.size, sentByB = toA.size)
    }
}
