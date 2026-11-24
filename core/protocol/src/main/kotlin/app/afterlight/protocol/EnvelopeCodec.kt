package app.afterlight.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException

/**
 * Wire format used between nodes (big-endian):
 *
 * | field            | encoding                       |
 * |------------------|--------------------------------|
 * | magic            | 2 bytes, "AL"                  |
 * | wire version     | u8                             |
 * | headerBytes      | u16 length + bytes             |
 * | encryptedPayload | i32 length + bytes             |
 * | signature        | u8 length + bytes              |
 * | hopCount         | u8                             |
 *
 * Decoding only checks framing. Call [EnvelopeValidator] afterwards for the protocol rules.
 */
object EnvelopeCodec {
    const val WIRE_VERSION = 1
    const val MAX_HEADER_BYTES = 512
    const val MAX_SIGNATURE_BYTES = 128

    /** Framing cap, above the validator's payload limit so oversized payloads are reported by the validator. */
    const val MAX_FRAMED_PAYLOAD_BYTES = 64 * 1024

    private val MAGIC = byteArrayOf('A'.code.toByte(), 'L'.code.toByte())

    fun encode(envelope: Envelope): ByteArray {
        val header = envelope.headerBytes
        val payload = envelope.encryptedPayload
        val signature = envelope.signature
        require(header.size in 1..MAX_HEADER_BYTES) { "header size out of range" }
        require(payload.size <= MAX_FRAMED_PAYLOAD_BYTES) { "payload too large to frame" }
        require(signature.size in 1..MAX_SIGNATURE_BYTES) { "signature size out of range" }
        require(envelope.hopCount in 0..255) { "hopCount out of range" }

        val out = ByteArrayOutputStream(8 + header.size + payload.size + signature.size)
        DataOutputStream(out).use { data ->
            data.write(MAGIC)
            data.writeByte(WIRE_VERSION)
            data.writeShort(header.size)
            data.write(header)
            data.writeInt(payload.size)
            data.write(payload)
            data.writeByte(signature.size)
            data.write(signature)
            data.writeByte(envelope.hopCount)
        }
        return out.toByteArray()
    }

    /** Returns `null` for anything that is not a well-framed envelope. Never throws on bad input. */
    fun decodeOrNull(bytes: ByteArray): Envelope? {
        val input = ByteArrayInputStream(bytes)
        val data = DataInputStream(input)
        return try {
            val magic = ByteArray(MAGIC.size).also { data.readFully(it) }
            if (!magic.contentEquals(MAGIC) || data.readUnsignedByte() != WIRE_VERSION) return null

            val headerSize = data.readUnsignedShort()
            if (headerSize !in 1..MAX_HEADER_BYTES) return null
            val header = ByteArray(headerSize).also { data.readFully(it) }

            val payloadSize = data.readInt()
            if (payloadSize !in 0..MAX_FRAMED_PAYLOAD_BYTES) return null
            val payload = ByteArray(payloadSize).also { data.readFully(it) }

            val signatureSize = data.readUnsignedByte()
            if (signatureSize !in 1..MAX_SIGNATURE_BYTES) return null
            val signature = ByteArray(signatureSize).also { data.readFully(it) }

            val hopCount = data.readUnsignedByte()
            if (input.available() != 0) return null
            Envelope(header, payload, signature, hopCount)
        } catch (_: EOFException) {
            null
        }
    }
}
