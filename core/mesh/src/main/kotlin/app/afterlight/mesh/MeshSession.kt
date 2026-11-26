package app.afterlight.mesh

import app.afterlight.protocol.Envelope
import app.afterlight.protocol.EnvelopeCodec
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.UUID

/** Frames exchanged over one radio connection (mesh-network R3). */
sealed interface SessionFrame {
    data class Inventory(val entries: List<InventoryEntry>) : SessionFrame
    data class Request(val ids: List<UUID>) : SessionFrame
    data class Envelopes(val envelopes: List<Envelope>) : SessionFrame
    data class Receipts(val ids: List<UUID>) : SessionFrame
}

/**
 * Binary framing (big-endian): magic "AS", u8 version, u8 type, then
 * - Inventory: u16 count + count x (16-byte id, i64 expiresAt)
 * - Request / Receipts: u16 count + count x 16-byte id
 * - Envelopes: u8 count + count x (i32 length + [EnvelopeCodec] bytes)
 *
 * Decoding never throws and returns `null` for anything malformed.
 */
object SessionCodec {
    const val VERSION = 1
    const val MAX_IDS = 1000
    const val MAX_ENVELOPES = 64
    private val MAGIC = byteArrayOf('A'.code.toByte(), 'S'.code.toByte())
    private const val INVENTORY = 1
    private const val REQUEST = 2
    private const val ENVELOPES = 3
    private const val RECEIPTS = 4

    fun encode(frame: SessionFrame): ByteArray {
        val out = ByteArrayOutputStream(256)
        DataOutputStream(out).use { data ->
            data.write(MAGIC)
            data.writeByte(VERSION)
            when (frame) {
                is SessionFrame.Inventory -> {
                    require(frame.entries.size <= MAX_IDS)
                    data.writeByte(INVENTORY)
                    data.writeShort(frame.entries.size)
                    frame.entries.forEach { data.writeUuid(it.id); data.writeLong(it.expiresAtMillis) }
                }
                is SessionFrame.Request -> data.ids(REQUEST, frame.ids)
                is SessionFrame.Receipts -> data.ids(RECEIPTS, frame.ids)
                is SessionFrame.Envelopes -> {
                    require(frame.envelopes.size <= MAX_ENVELOPES)
                    data.writeByte(ENVELOPES)
                    data.writeByte(frame.envelopes.size)
                    frame.envelopes.forEach {
                        val bytes = EnvelopeCodec.encode(it)
                        data.writeInt(bytes.size)
                        data.write(bytes)
                    }
                }
            }
        }
        return out.toByteArray()
    }

    fun decodeOrNull(bytes: ByteArray): SessionFrame? {
        val input = ByteArrayInputStream(bytes)
        val data = DataInputStream(input)
        return try {
            val magic = ByteArray(MAGIC.size).also { data.readFully(it) }
            if (!magic.contentEquals(MAGIC) || data.readUnsignedByte() != VERSION) return null
            val frame = when (data.readUnsignedByte()) {
                INVENTORY -> {
                    val count = data.readUnsignedShort()
                    if (count > MAX_IDS) return null
                    SessionFrame.Inventory(List(count) { InventoryEntry(data.readUuid(), data.readLong()) })
                }
                REQUEST -> SessionFrame.Request(data.readIds() ?: return null)
                RECEIPTS -> SessionFrame.Receipts(data.readIds() ?: return null)
                ENVELOPES -> {
                    val count = data.readUnsignedByte()
                    if (count > MAX_ENVELOPES) return null
                    SessionFrame.Envelopes(
                        List(count) {
                            val length = data.readInt()
                            if (length !in 1..input.available()) return null
                            EnvelopeCodec.decodeOrNull(ByteArray(length).also { data.readFully(it) }) ?: return null
                        },
                    )
                }
                else -> return null
            }
            if (input.available() != 0) null else frame
        } catch (_: EOFException) {
            null
        }
    }

    private fun DataOutputStream.ids(type: Int, ids: List<UUID>) {
        require(ids.size <= MAX_IDS)
        writeByte(type)
        writeShort(ids.size)
        ids.forEach { writeUuid(it) }
    }

    private fun DataInputStream.readIds(): List<UUID>? {
        val count = readUnsignedShort()
        if (count > MAX_IDS) return null
        return List(count) { readUuid() }
    }

    private fun DataOutputStream.writeUuid(id: UUID) {
        writeLong(id.mostSignificantBits)
        writeLong(id.leastSignificantBits)
    }

    private fun DataInputStream.readUuid(): UUID = UUID(readLong(), readLong())
}

/**
 * One sync session with one peer over any byte transport. Both sides call [start] when the link
 * opens and [onFrame] for every received payload; the exchange is the same as [MeshSync.encounter]:
 * inventory, request what is missing, send it, return receipts.
 *
 * Not thread-safe: the transport calls it from a single thread or under the node's lock.
 */
class MeshSession(
    private val node: MeshNode,
    private val peer: String,
    private val send: (ByteArray) -> Unit,
) {
    /** Sends this node's inventory. Call on connect and again whenever new messages are stored. */
    fun start(nowMillis: Long) {
        send(SessionCodec.encode(SessionFrame.Inventory(node.inventory(nowMillis).take(SessionCodec.MAX_IDS))))
    }

    /** Handles one received payload. Returns the receive outcome when envelopes were stored. */
    fun onFrame(bytes: ByteArray, nowMillis: Long): ReceiveOutcome? {
        when (val frame = SessionCodec.decodeOrNull(bytes) ?: return null) {
            is SessionFrame.Inventory -> {
                val wanted = node.missingFrom(frame.entries, nowMillis)
                if (wanted.isNotEmpty()) send(SessionCodec.encode(SessionFrame.Request(wanted)))
            }
            is SessionFrame.Request -> {
                node.envelopesFor(frame.ids, nowMillis).chunked(SessionCodec.MAX_ENVELOPES).forEach {
                    send(SessionCodec.encode(SessionFrame.Envelopes(it)))
                }
            }
            is SessionFrame.Envelopes -> {
                val outcome = node.receive(frame.envelopes, peer, nowMillis)
                if (outcome.receipts.isNotEmpty()) send(SessionCodec.encode(SessionFrame.Receipts(outcome.receipts)))
                return outcome
            }
            is SessionFrame.Receipts -> node.onReceipts(frame.ids, peer, nowMillis)
        }
        return null
    }
}
