package app.afterlight.mesh

import app.afterlight.crypto.PayloadSealer
import app.afterlight.crypto.RecipientKeys
import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.LocationSource
import app.afterlight.protocol.MessageType
import app.afterlight.protocol.PayloadCodec
import app.afterlight.protocol.SightingPayload
import app.afterlight.protocol.SosPayload
import app.afterlight.protocol.SosTrigger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.util.UUID

class SightingAndLimitsTest : FunSpec({

    test("metro scenario: last known fix and a fixed-node sighting reach the rescuer; the passenger reads nothing") {
        val rescuerKeys = RecipientKeys.generate()
        val familyKeys = RecipientKeys.generate()
        val rescuerSigner = TinkSigner()
        val trusted = listOf(rescuerSigner.publicKey)
        val rescuerKeyId = rescuerKeys.keyId
        val ana = TestDevice("ana", trusted)
        val passenger = TestDevice("passenger", trusted)
        val platformNode = TestDevice("platform-2", trusted)
        val rescuer = TestDevice("rescuer", trusted, ownRecipientKeyIds = listOf(rescuerKeyId), signer = rescuerSigner)
        val passengerKeys = RecipientKeys.generate()

        // 10:30 Ana enters the station: last known fix. 10:42 SOS in the tunnel, no current fix.
        val t1030 = T0
        val t1042 = T0 + 12 * MINUTE
        val lastKnown = LocationFix.of(-0.2201, -78.5123, 8, LocationSource.GNSS, t1030)
        val sosId = UUID.randomUUID()
        val sosPlain = PayloadCodec.encode(
            SosPayload(SosTrigger.MANUAL, "Ana", currentFix = null, lastKnownFix = lastKnown, evidence = listOf(Evidence.HeartRate(42, t1042 - MINUTE, "watch"))),
        )
        val sealed = PayloadSealer.seal(sosPlain, listOf(rescuerKeys.publicKey, familyKeys.publicKey), sosId)
        ana.node.originate(ana.factory.sos(rescuerKeyId, sealed, t1042, id = sosId), t1042)

        // The passenger carries the SOS but cannot read it.
        MeshSync.encounter(ana.node, passenger.node, t1042)
        PayloadSealer.openOrNull(passenger.node.stored().single { it.id == sosId }.envelope.encryptedPayload, passengerKeys, sosId).shouldBeNull()

        // 10:43 the platform node receives it and signs a sighting with its configured position.
        val t1043 = t1042 + MINUTE
        val outcome = platformNode.node.receive(passenger.node.envelopesFor(listOf(sosId), t1043), "passenger", t1043)
        val newSos = outcome.newSos.single()
        val sightingId = UUID.randomUUID()
        val sightingPlain = PayloadCodec.encode(
            SightingPayload(t1043, "Platform 2, Central station", LocationFix.of(-0.2205, -78.5120, 5, LocationSource.FIXED_NODE, t1043), fixedNode = true),
        )
        val sighting = platformNode.factory.sighting(newSos.header, PayloadSealer.seal(sightingPlain, listOf(rescuerKeys.publicKey), sightingId), t1043, id = sightingId)
        platformNode.node.originate(sighting, t1043)

        MeshSync.encounter(platformNode.node, rescuer.node, t1043 + MINUTE)

        // The rescuer decrypts both and sees the clues with their own times.
        val inbox = rescuer.node.sosForMe().single()
        val sos = PayloadCodec.decodeSosOrNull(PayloadSealer.openOrNull(inbox.envelope.encryptedPayload, rescuerKeys, sosId)!!).shouldNotBeNull()
        sos.currentFix.shouldBeNull()
        sos.lastKnownFix shouldBe lastKnown
        val storedSighting = rescuer.node.stored().single { it.header.type == MessageType.SIGHTING }
        storedSighting.header.refersTo shouldBe sosId
        val clue = PayloadCodec.decodeSightingOrNull(PayloadSealer.openOrNull(storedSighting.envelope.encryptedPayload, rescuerKeys, sightingId)!!)!!
        clue.nodeLabel shouldBe "Platform 2, Central station"
        clue.receivedAtMillis shouldBe t1043

        // Family can open the SOS too, without being on the mesh path.
        PayloadSealer.openOrNull(inbox.envelope.encryptedPayload, familyKeys, sosId).shouldNotBeNull()
    }

    test("newSos lists an SOS only the first time it is stored") {
        val s = Scenario()
        val sosId = s.citizen.sendSos(T0)
        val batch = s.citizen.node.envelopesFor(listOf(sosId), T0)
        s.relay.node.receive(batch, "A", T0).newSos.map { it.id } shouldBe listOf(sosId)
        s.relay.node.receive(batch, "A", T0).newSos.shouldBeEmpty()
    }

    test("a sighting never outlives its SOS and is addressed to the same recipient") {
        val s = Scenario()
        s.citizen.sendSos(T0, ttl = 30 * MINUTE)
        val sos = s.citizen.node.stored().single()
        val sighting = s.relay.factory.sighting(sos.header, ByteArray(16), T0 + MINUTE)
        val header = (EnvelopeValidator(TinkVerifier).validate(sighting, T0 + MINUTE) as app.afterlight.protocol.ValidationResult.Valid).header
        header.expiresAtMillis shouldBe sos.header.expiresAtMillis
        header.recipientKeyId.contentEquals(sos.header.recipientKeyId) shouldBe true
    }

    test("one peer cannot flood a node by rotating origin pseudonyms") {
        val limits = MeshLimits(maxAcceptedPerPeer = 10, maxMessagesPerOrigin = 1000)
        val target = TestDevice("T", trustedRescuerKeys = emptyList(), limits = limits)
        val flood = (1..30).map { i -> TestDevice("origin-$i", emptyList()).factory.sos(RESCUER_KEY_ID, ByteArray(8), T0) }
        val outcome = target.node.receive(flood, "attacker", T0)
        outcome.accepted shouldBe 10
        outcome.rejected[MeshRejection.RATE_LIMITED.name] shouldBe 20
        // A different peer is not affected, and the window frees up after an hour.
        target.node.receive(listOf(TestDevice("other", emptyList()).factory.sos(RESCUER_KEY_ID, ByteArray(8), T0)), "honest", T0).accepted shouldBe 1
        val later = T0 + 61 * MINUTE
        target.node.receive(listOf(TestDevice("late", emptyList()).factory.sos(RESCUER_KEY_ID, ByteArray(8), later)), "attacker", later).accepted shouldBe 1
    }

    test("a flood of sightings cannot evict a stored SOS when storage is full") {
        val limits = MeshLimits(maxStoredMessages = 5, maxMessagesPerOrigin = 1000, maxAcceptedPerPeer = 1000)
        val s = Scenario()
        val relay = TestDevice("R", emptyList(), limits = limits)
        val sosId = s.citizen.sendSos(T0)
        relay.node.receive(s.citizen.node.envelopesFor(listOf(sosId), T0), "A", T0)
        val sosHeader = relay.node.stored().single().header
        val sightings = (1..20).map { i -> TestDevice("n$i", emptyList()).factory.sighting(sosHeader, ByteArray(8), T0 + i) }
        relay.node.receive(sightings, "flooder", T0 + 30)
        relay.node.stored() shouldHaveSize 5
        relay.node.storedIds().contains(sosId) shouldBe true
    }
})
