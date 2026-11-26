package app.afterlight.protocol

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

class EnvelopeValidatorTest : FunSpec({

    val signer = TestSigner()
    val validator = EnvelopeValidator(TinkTestVerifier)

    fun reasonOf(envelope: Envelope): RejectionReason? =
        (validator.validate(envelope, NOW) as? ValidationResult.Invalid)?.reason

    test("a correctly signed envelope is accepted") {
        validator.validate(signedEnvelope(signer), NOW).shouldBeInstanceOf<ValidationResult.Valid>()
    }

    test("property: altering any single bit of header, payload or signature is always rejected") {
        val original = signedEnvelope(signer)
        val parts = listOf(original.headerBytes, original.encryptedPayload, original.signature)
        val totalBits = parts.sumOf { it.size } * 8

        checkAll(Arb.int(0 until totalBits)) { bit ->
            val copies = parts.map { it.copyOf() }
            var offset = bit / 8
            val target = copies.first { part ->
                (offset < part.size).also { inThisPart -> if (!inThisPart) offset -= part.size }
            }
            target[offset] = (target[offset].toInt() xor (1 shl (bit % 8))).toByte()
            val tampered = Envelope(copies[0], copies[1], copies[2], original.hopCount)

            validator.validate(tampered, NOW).shouldBeInstanceOf<ValidationResult.Invalid>()
        }
    }

    test("property: hopCount is outside the signature, so any count within maxHops stays valid") {
        val header = sampleHeader(signer.publicKey, maxHops = 10)
        val original = signedEnvelope(signer, header)
        checkAll(Arb.int(0..10)) { hops ->
            validator.validate(original.withHopCount(hops), NOW).shouldBeInstanceOf<ValidationResult.Valid>()
        }
    }

    test("property: hopCount above maxHops is always rejected") {
        val original = signedEnvelope(signer, sampleHeader(signer.publicKey, maxHops = 5))
        checkAll(Arb.int(6..1_000)) { hops ->
            reasonOf(original.withHopCount(hops)) shouldBe RejectionReason.HOP_LIMIT_EXCEEDED
        }
    }

    test("property: a node never forwards once hopCount reaches maxHops or the message expired") {
        val header = sampleHeader(signer.publicKey, maxHops = 4, expiresAt = NOW + HOUR)
        val envelope = signedEnvelope(signer, header)
        checkAll(Arb.int(0..8), Arb.int(-2..2)) { hops, hoursFromNow ->
            val now = NOW + hoursFromNow * HOUR
            val expected = hops < 4 && header.expiresAtMillis > now
            validator.canForward(header, envelope.withHopCount(hops), now) shouldBe expected
        }
    }

    test("expired message is rejected") {
        val envelope = signedEnvelope(signer, sampleHeader(signer.publicKey, createdAt = NOW - 2 * HOUR, expiresAt = NOW - 1))
        reasonOf(envelope) shouldBe RejectionReason.EXPIRED
    }

    test("TTL longer than the limit is rejected") {
        val envelope = signedEnvelope(signer, sampleHeader(signer.publicKey, expiresAt = NOW + 25 * HOUR))
        reasonOf(envelope) shouldBe RejectionReason.TTL_TOO_LONG
    }

    test("message created too far in the future is rejected") {
        val envelope = signedEnvelope(signer, sampleHeader(signer.publicKey, createdAt = NOW + HOUR, expiresAt = NOW + 2 * HOUR))
        reasonOf(envelope) shouldBe RejectionReason.CREATED_IN_FUTURE
    }

    test("small clock skew is tolerated") {
        val envelope = signedEnvelope(signer, sampleHeader(signer.publicKey, createdAt = NOW + 60_000, expiresAt = NOW + HOUR))
        validator.validate(envelope, NOW).shouldBeInstanceOf<ValidationResult.Valid>()
    }

    test("payload above the size limit is rejected") {
        val envelope = signedEnvelope(signer, payload = ByteArray(ProtocolLimits().maxPayloadBytes + 1))
        reasonOf(envelope) shouldBe RejectionReason.PAYLOAD_TOO_LARGE
    }

    test("unsupported version is rejected") {
        reasonOf(signedEnvelope(signer, sampleHeader(signer.publicKey, version = 2))) shouldBe RejectionReason.UNSUPPORTED_VERSION
    }

    test("maxHops of zero or above the cap is rejected") {
        reasonOf(signedEnvelope(signer, sampleHeader(signer.publicKey, maxHops = 0))) shouldBe RejectionReason.INVALID_MAX_HOPS
        reasonOf(signedEnvelope(signer, sampleHeader(signer.publicKey, maxHops = 17))) shouldBe RejectionReason.INVALID_MAX_HOPS
    }

    test("ACK and SIGHTING must reference a message and no other type may do so") {
        reasonOf(signedEnvelope(signer, sampleHeader(signer.publicKey, type = MessageType.SIGHTING, refersTo = null))) shouldBe
            RejectionReason.INVALID_ACK_REFERENCE
        validator.validate(signedEnvelope(signer, sampleHeader(signer.publicKey, type = MessageType.SIGHTING)), NOW)
            .shouldBeInstanceOf<ValidationResult.Valid>()
        reasonOf(signedEnvelope(signer, sampleHeader(signer.publicKey, type = MessageType.ACK, refersTo = null))) shouldBe
            RejectionReason.INVALID_ACK_REFERENCE
        reasonOf(signedEnvelope(signer, sampleHeader(signer.publicKey, type = MessageType.SOS, refersTo = java.util.UUID.randomUUID()))) shouldBe
            RejectionReason.INVALID_ACK_REFERENCE
        validator.validate(signedEnvelope(signer, sampleHeader(signer.publicKey, type = MessageType.ACK)), NOW)
            .shouldBeInstanceOf<ValidationResult.Valid>()
    }

    test("signature from a different key is rejected") {
        val other = TestSigner()
        val header = sampleHeader(signer.publicKey)
        val headerBytes = HeaderCodec.encode(header)
        val payload = ByteArray(16)
        val forged = Envelope(headerBytes, payload, other.sign(headerBytes, payload), 0)
        reasonOf(forged) shouldBe RejectionReason.INVALID_SIGNATURE
    }

    test("malformed header bytes are rejected before signature verification") {
        reasonOf(Envelope(byteArrayOf(1, 2, 3), ByteArray(8), ByteArray(64), 0)) shouldBe RejectionReason.MALFORMED_HEADER
    }
})
