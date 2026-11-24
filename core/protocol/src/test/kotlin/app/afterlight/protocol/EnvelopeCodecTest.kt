package app.afterlight.protocol

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

class EnvelopeCodecTest : FunSpec({

    val arbEnvelope = io.kotest.property.arbitrary.arbitrary {
        Envelope(
            headerBytes = Arb.byteArray(Arb.int(1..EnvelopeCodec.MAX_HEADER_BYTES), Arb.byte()).bind(),
            encryptedPayload = Arb.byteArray(Arb.int(0..2_048), Arb.byte()).bind(),
            signature = Arb.byteArray(Arb.int(1..EnvelopeCodec.MAX_SIGNATURE_BYTES), Arb.byte()).bind(),
            hopCount = Arb.int(0..255).bind(),
        )
    }

    fun Envelope.sameAs(other: Envelope) =
        headerBytes.contentEquals(other.headerBytes) &&
            encryptedPayload.contentEquals(other.encryptedPayload) &&
            signature.contentEquals(other.signature) &&
            hopCount == other.hopCount

    test("property: decode(encode(envelope)) returns the same envelope") {
        checkAll(arbEnvelope) { envelope ->
            EnvelopeCodec.decodeOrNull(EnvelopeCodec.encode(envelope)).shouldNotBeNull().sameAs(envelope) shouldBe true
        }
    }

    test("property: every strict prefix is rejected") {
        checkAll(50, arbEnvelope) { envelope ->
            val bytes = EnvelopeCodec.encode(envelope)
            for (length in 0 until bytes.size) {
                EnvelopeCodec.decodeOrNull(bytes.copyOf(length)).shouldBeNull()
            }
        }
    }

    test("property: random bytes never crash the decoder") {
        checkAll(Arb.byteArray(Arb.int(0..600), Arb.byte())) { bytes ->
            EnvelopeCodec.decodeOrNull(bytes) // must return a value or null, never throw
        }
    }

    test("trailing bytes are rejected") {
        val bytes = EnvelopeCodec.encode(Envelope(byteArrayOf(1), ByteArray(0), byteArrayOf(2), 0))
        EnvelopeCodec.decodeOrNull(bytes + byteArrayOf(0)).shouldBeNull()
    }

    test("a signed envelope survives the wire and still validates, at any hop count") {
        val signer = TestSigner()
        val validator = EnvelopeValidator(TinkTestVerifier)
        val original = signedEnvelope(signer)
        checkAll(Arb.int(0..10)) { hops ->
            val received = EnvelopeCodec.decodeOrNull(EnvelopeCodec.encode(original.withHopCount(hops))).shouldNotBeNull()
            validator.validate(received, NOW).shouldBeInstanceOf<ValidationResult.Valid>()
        }
    }
})
