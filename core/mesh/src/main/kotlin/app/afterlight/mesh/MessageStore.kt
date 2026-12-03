package app.afterlight.mesh

import java.util.UUID

/**
 * Persistence port of the mesh engine. The Android app implements it with plain SQLite
 * (`SqliteMessageStore`); tests and the on-device simulation use [InMemoryMessageStore].
 *
 * "Seen" ids outlive deleted messages so a message is never accepted twice, and "cured" ids
 * record SOS messages already acknowledged by a trusted rescuer.
 */
interface MessageStore {
    fun get(id: UUID): StoredMessage?
    fun all(): List<StoredMessage>
    fun put(message: StoredMessage)
    fun remove(id: UUID)

    fun isSeen(id: UUID): Boolean
    fun markSeen(id: UUID, expiresAtMillis: Long)
    fun forgetSeenExpiredBefore(nowMillis: Long)

    fun isCured(id: UUID): Boolean
    fun markCured(id: UUID, expiresAtMillis: Long)

    fun delivery(id: UUID): DeliveryRecord?
    fun putDelivery(record: DeliveryRecord)
    fun deliveries(): List<DeliveryRecord>
}

class InMemoryMessageStore : MessageStore {
    private val messages = LinkedHashMap<UUID, StoredMessage>()
    private val seen = HashMap<UUID, Long>()
    private val cured = HashMap<UUID, Long>()
    private val deliveryRecords = LinkedHashMap<UUID, DeliveryRecord>()

    override fun get(id: UUID): StoredMessage? = messages[id]
    override fun all(): List<StoredMessage> = messages.values.toList()
    override fun put(message: StoredMessage) { messages[message.id] = message }
    override fun remove(id: UUID) { messages.remove(id) }

    override fun isSeen(id: UUID): Boolean = id in seen
    override fun markSeen(id: UUID, expiresAtMillis: Long) { seen[id] = expiresAtMillis }
    override fun forgetSeenExpiredBefore(nowMillis: Long) {
        seen.values.removeAll { it <= nowMillis }
        cured.values.removeAll { it <= nowMillis }
    }

    override fun isCured(id: UUID): Boolean = id in cured
    override fun markCured(id: UUID, expiresAtMillis: Long) { cured[id] = expiresAtMillis }

    override fun delivery(id: UUID): DeliveryRecord? = deliveryRecords[id]
    override fun putDelivery(record: DeliveryRecord) { deliveryRecords[record.messageId] = record }
    override fun deliveries(): List<DeliveryRecord> = deliveryRecords.values.toList()
}
