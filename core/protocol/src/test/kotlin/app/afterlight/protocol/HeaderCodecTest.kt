package app.afterlight.protocol

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

class HeaderCodecTest : FunSpec({

    test("property: decode(encode(header)) returns the same header") {
        checkAll(arbHeader) { header ->
            HeaderCodec.decode(HeaderCodec.encode(header)) shouldBe header
        }
    }

    test("property: encoding is deterministic") {
        checkAll(arbHeader) { header ->
            HeaderCodec.encode(header).contentEquals(HeaderCodec.encode(header)) shouldBe true
        }
    }

    test("property: every strict prefix of a valid header is rejected") {
        checkAll(arbHeader) { header ->
            val bytes = HeaderCodec.encode(header)
            for (length in 0 until bytes.size) {
                HeaderCodec.decodeOrNull(bytes.copyOf(length)).shouldBeNull()
            }
        }
    }

    test("property: trailing bytes are rejected") {
        checkAll(arbHeader, Arb.byteArray(Arb.int(1..8), Arb.byte())) { header, extra ->
            HeaderCodec.decodeOrNull(HeaderCodec.encode(header) + extra).shouldBeNull()
        }
    }

    test("unknown message type code is rejected") {
        val bytes = HeaderCodec.encode(sampleHeader(TestSigner().publicKey))
        bytes[TYPE_OFFSET] = 99
        HeaderCodec.decodeOrNull(bytes).shouldBeNull()
    }

    test("empty pseudonym cannot be encoded") {
        val result = runCatching {
            HeaderCodec.encode(
                EnvelopeHeader(
                    version = 1, id = java.util.UUID.randomUUID(), type = MessageType.SOS,
                    originPseudonym = ByteArray(0), recipientKeyId = byteArrayOf(1),
                    createdAtMillis = NOW, expiresAtMillis = NOW + HOUR, priority = Priority.LOW,
                    maxHops = 3, refersTo = null, senderSigningKey = ByteArray(32),
                ),
            )
        }
        result.isFailure shouldBe true
    }
}) {
    private companion object {
        /** version (1 byte) + id (16 bytes). */
        const val TYPE_OFFSET = 17
    }
}
