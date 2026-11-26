package app.afterlight.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.UUID

/**
 * Deterministic binary encoding of [EnvelopeHeader] (big-endian):
 *
 * | field             | encoding                              |
 * |-------------------|---------------------------------------|
 * | version           | u8                                    |
 * | id                | 16 bytes (UUID most/least significant)|
 * | type              | u8                                    |
 * | originPseudonym   | u8 length (1..32) + bytes             |
 * | recipientKeyId    | u8 length (1..32) + bytes             |
 * | createdAtMillis   | i64                                   |
 * | expiresAtMillis   | i64                                   |
 * | priority          | u8                                    |
 * | maxHops           | u8                                    |
 * | refersTo            | u8 flag (0 or 1) + 16 bytes if 1      |
 * | senderSigningKey  | 32 bytes                              |
 *
 * Decoding rejects unknown codes, out-of-range lengths, truncation and trailing bytes.
 */
object HeaderCodec {
    const val CURRENT_VERSION = 1
    const val SIGNING_KEY_SIZE = 32
    const val MAX_ID_FIELD_SIZE = 32

    fun encode(header: EnvelopeHeader): ByteArray {
        require(header.version in 0..255) { "version out of range" }
        require(header.maxHops in 0..255) { "maxHops out of range" }
        requireIdField(header.originPseudonym, "originPseudonym")
        requireIdField(header.recipientKeyId, "recipientKeyId")
        require(header.senderSigningKey.size == SIGNING_KEY_SIZE) { "senderSigningKey must be $SIGNING_KEY_SIZE bytes" }

        val out = ByteArrayOutputStream(128)
        DataOutputStream(out).use { data ->
            data.writeByte(header.version)
            data.writeUuid(header.id)
            data.writeByte(header.type.code)
            data.writeShortField(header.originPseudonym)
            data.writeShortField(header.recipientKeyId)
            data.writeLong(header.createdAtMillis)
            data.writeLong(header.expiresAtMillis)
            data.writeByte(header.priority.code)
            data.writeByte(header.maxHops)
            val refersTo = header.refersTo
            if (refersTo == null) {
                data.writeByte(0)
            } else {
                data.writeByte(1)
                data.writeUuid(refersTo)
            }
            data.write(header.senderSigningKey)
        }
        return out.toByteArray()
    }

    /** Returns `null` when [bytes] is not a well-formed header. */
    fun decodeOrNull(bytes: ByteArray): EnvelopeHeader? = try {
        decode(bytes)
    } catch (_: MalformedHeaderException) {
        null
    }

    fun decode(bytes: ByteArray): EnvelopeHeader {
        val input = ByteArrayInputStream(bytes)
        val data = DataInputStream(input)
        try {
            val version = data.readUnsignedByte()
            val id = data.readUuid()
            val type = MessageType.fromCode(data.readUnsignedByte()) ?: malformed("unknown message type")
            val origin = data.readShortField("originPseudonym")
            val recipient = data.readShortField("recipientKeyId")
            val createdAt = data.readLong()
            val expiresAt = data.readLong()
            val priority = Priority.fromCode(data.readUnsignedByte()) ?: malformed("unknown priority")
            val maxHops = data.readUnsignedByte()
            val refersTo = when (data.readUnsignedByte()) {
                0 -> null
                1 -> data.readUuid()
                else -> malformed("invalid refersTo flag")
            }
            val signingKey = ByteArray(SIGNING_KEY_SIZE).also { data.readFully(it) }
            if (input.available() != 0) malformed("trailing bytes")
            return EnvelopeHeader(
                version = version,
                id = id,
                type = type,
                originPseudonym = origin,
                recipientKeyId = recipient,
                createdAtMillis = createdAt,
                expiresAtMillis = expiresAt,
                priority = priority,
                maxHops = maxHops,
                refersTo = refersTo,
                senderSigningKey = signingKey,
            )
        } catch (_: EOFException) {
            malformed("truncated header")
        }
    }

    private fun requireIdField(value: ByteArray, name: String) {
        require(value.size in 1..MAX_ID_FIELD_SIZE) { "$name must be 1..$MAX_ID_FIELD_SIZE bytes" }
    }

    private fun DataOutputStream.writeUuid(uuid: UUID) {
        writeLong(uuid.mostSignificantBits)
        writeLong(uuid.leastSignificantBits)
    }

    private fun DataInputStream.readUuid(): UUID = UUID(readLong(), readLong())

    private fun DataOutputStream.writeShortField(value: ByteArray) {
        writeByte(value.size)
        write(value)
    }

    private fun DataInputStream.readShortField(name: String): ByteArray {
        val length = readUnsignedByte()
        if (length !in 1..MAX_ID_FIELD_SIZE) malformed("$name length out of range")
        return ByteArray(length).also { readFully(it) }
    }

    private fun malformed(reason: String): Nothing = throw MalformedHeaderException(reason)
}

class MalformedHeaderException(message: String) : RuntimeException(message)
