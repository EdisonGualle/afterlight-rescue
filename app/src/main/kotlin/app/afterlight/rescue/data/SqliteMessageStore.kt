package app.afterlight.rescue.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.afterlight.mesh.DeliveryEvent
import app.afterlight.mesh.DeliveryRecord
import app.afterlight.mesh.DeliveryState
import app.afterlight.mesh.MessageStore
import app.afterlight.mesh.StoredMessage
import app.afterlight.protocol.EnvelopeCodec
import app.afterlight.protocol.HeaderCodec
import java.util.UUID

/**
 * Persistent [MessageStore] (mesh-network R1): the outbox, seen and cured ids and delivery
 * timelines survive app restarts and reboots. Envelopes are stored in their wire format, so
 * signatures are always verified over the exact bytes that were received.
 *
 * Plain SQLite instead of Room keeps the build free of annotation processing; the mesh engine
 * only sees the [MessageStore] port, so the implementation can be swapped.
 */
class SqliteMessageStore(context: Context, name: String? = DB_NAME) : SQLiteOpenHelper(context, name, null, DB_VERSION), MessageStore {

    init {
        // Write-ahead logging: receiving a batch costs far fewer disk syncs.
        setWriteAheadLoggingEnabled(true)
    }

    /** Runs [block] in one transaction, for example a whole received batch. */
    fun <T> inTransaction(block: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            return block().also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE messages (id TEXT PRIMARY KEY, envelope BLOB NOT NULL, received_at INTEGER NOT NULL, received_from TEXT, own INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE seen (id TEXT PRIMARY KEY, expires_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE cured (id TEXT PRIMARY KEY, expires_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE delivery_events (message_id TEXT NOT NULL, seq INTEGER NOT NULL, state TEXT NOT NULL, at INTEGER NOT NULL, via TEXT, PRIMARY KEY (message_id, seq))")
        db.execSQL("CREATE TABLE uploaded (id TEXT PRIMARY KEY, expires_at INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun get(id: UUID): StoredMessage? =
        readableDatabase.query("messages", null, "id = ?", arrayOf(id.toString()), null, null, null).use { c ->
            if (c.moveToFirst()) row(c) else null
        }

    override fun all(): List<StoredMessage> =
        readableDatabase.query("messages", null, null, null, null, null, "received_at").use { c ->
            buildList { while (c.moveToNext()) row(c)?.let(::add) }
        }

    override fun put(message: StoredMessage) {
        val values = ContentValues().apply {
            put("id", message.id.toString())
            put("envelope", EnvelopeCodec.encode(message.envelope))
            put("received_at", message.receivedAtMillis)
            put("received_from", message.receivedFrom)
            put("own", if (message.own) 1 else 0)
        }
        writableDatabase.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun remove(id: UUID) {
        writableDatabase.delete("messages", "id = ?", arrayOf(id.toString()))
    }

    override fun isSeen(id: UUID): Boolean = exists("seen", id)

    override fun markSeen(id: UUID, expiresAtMillis: Long) = upsertExpiry("seen", id, expiresAtMillis)

    override fun forgetSeenExpiredBefore(nowMillis: Long) {
        val args = arrayOf(nowMillis.toString())
        writableDatabase.delete("seen", "expires_at <= ?", args)
        writableDatabase.delete("cured", "expires_at <= ?", args)
        writableDatabase.delete("uploaded", "expires_at <= ?", args)
    }

    override fun isCured(id: UUID): Boolean = exists("cured", id)

    override fun markCured(id: UUID, expiresAtMillis: Long) = upsertExpiry("cured", id, expiresAtMillis)

    override fun delivery(id: UUID): DeliveryRecord? {
        val events = readableDatabase.query("delivery_events", null, "message_id = ?", arrayOf(id.toString()), null, null, "seq").use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(DeliveryEvent(DeliveryState.valueOf(c.getString(c.getColumnIndexOrThrow("state"))), c.getLong(c.getColumnIndexOrThrow("at")), c.getString(c.getColumnIndexOrThrow("via"))))
                }
            }
        }
        return if (events.isEmpty()) null else DeliveryRecord(id, events)
    }

    override fun putDelivery(record: DeliveryRecord) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("delivery_events", "message_id = ?", arrayOf(record.messageId.toString()))
            record.events.forEachIndexed { seq, event ->
                db.insert(
                    "delivery_events",
                    null,
                    ContentValues().apply {
                        put("message_id", record.messageId.toString())
                        put("seq", seq)
                        put("state", event.state.name)
                        put("at", event.atMillis)
                        put("via", event.via)
                    },
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun deliveries(): List<DeliveryRecord> {
        val ids = readableDatabase.rawQuery("SELECT DISTINCT message_id FROM delivery_events", null).use { c ->
            buildList { while (c.moveToNext()) add(UUID.fromString(c.getString(0))) }
        }
        return ids.mapNotNull(::delivery)
    }

    /** Gateway bookkeeping: messages the server already accepted (sos-management R8.5). */
    fun isUploaded(id: UUID): Boolean = exists("uploaded", id)

    fun markUploaded(id: UUID, expiresAtMillis: Long) = upsertExpiry("uploaded", id, expiresAtMillis)

    /** Erases every message, id and timeline (sos-management R4.2). */
    fun eraseAll() {
        listOf("messages", "seen", "cured", "delivery_events", "uploaded").forEach { writableDatabase.delete(it, null, null) }
    }

    private fun row(c: android.database.Cursor): StoredMessage? {
        // A row that no longer decodes is skipped rather than crashing the relay.
        val envelope = EnvelopeCodec.decodeOrNull(c.getBlob(c.getColumnIndexOrThrow("envelope"))) ?: return null
        val header = HeaderCodec.decodeOrNull(envelope.headerBytes) ?: return null
        return StoredMessage(
            header = header,
            envelope = envelope,
            receivedAtMillis = c.getLong(c.getColumnIndexOrThrow("received_at")),
            receivedFrom = c.getString(c.getColumnIndexOrThrow("received_from")),
            own = c.getInt(c.getColumnIndexOrThrow("own")) == 1,
        )
    }

    private fun exists(table: String, id: UUID): Boolean =
        readableDatabase.query(table, arrayOf("id"), "id = ?", arrayOf(id.toString()), null, null, null).use { it.moveToFirst() }

    private fun upsertExpiry(table: String, id: UUID, expiresAtMillis: Long) {
        val values = ContentValues().apply {
            put("id", id.toString())
            put("expires_at", expiresAtMillis)
        }
        writableDatabase.insertWithOnConflict(table, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private companion object {
        const val DB_NAME = "mesh.db"
        const val DB_VERSION = 1
    }
}
