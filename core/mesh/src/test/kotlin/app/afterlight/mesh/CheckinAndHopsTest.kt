package app.afterlight.mesh

import app.afterlight.crypto.PayloadSealer
import app.afterlight.crypto.RecipientKeys
import app.afterlight.protocol.CheckinAnswer
import app.afterlight.protocol.CheckinRequestPayload
import app.afterlight.protocol.CheckinResponsePayload
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.MessageType
import app.afterlight.protocol.PayloadCodec
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.util.UUID

class CheckinAndHopsTest : FunSpec({

    test("a relay that inflates hopCount cannot stop the SOS: a later honest copy restores it") {
        val s = Scenario()
        val sosId = s.citizen.sendSos(T0, maxHops = 3)
        val honest = s.citizen.node.envelopesFor(listOf(sosId), T0).single()
        val inflated = honest.withHopCount(3)

        // The relay first receives the inflated copy: it would not forward it.
        s.relay.node.receive(listOf(inflated), "attacker", T0)
        s.relay.node.inventory(T0).map { it.id }.contains(sosId) shouldBe false

        // Then the honest copy arrives from the citizen: forwarding resumes.
        s.relay.node.receive(listOf(honest), "A", T0 + 1)
        s.relay.node.stored().single { it.id == sosId }.envelope.hopCount shouldBe 1
        s.relay.node.inventory(T0 + 1).map { it.id }.contains(sosId) shouldBe true
    }

    test("a copy with more hops never replaces the stored one") {
        val s = Scenario()
        val sosId = s.citizen.sendSos(T0)
        val honest = s.citizen.node.envelopesFor(listOf(sosId), T0).single()
        s.relay.node.receive(listOf(honest), "A", T0)
        s.relay.node.receive(listOf(honest.withHopCount(5)), "X", T0)
        s.relay.node.stored().single { it.id == sosId }.envelope.hopCount shouldBe 1
    }

    test("check-in: family asks, the person answers, only the asker can read the answer") {
        val anaKeys = RecipientKeys.generate()
        val momKeys = RecipientKeys.generate()
        val stranger = RecipientKeys.generate()
        val mom = TestDevice("mom", emptyList())
        val relay = TestDevice("relay", emptyList())
        val ana = TestDevice("ana", emptyList(), ownRecipientKeyIds = listOf(anaKeys.keyId))

        val requestId = UUID.randomUUID()
        val request = CheckinRequestPayload("Mom", T0, momKeys.publicKey)
        val sealedRequest = PayloadSealer.seal(PayloadCodec.encode(request), listOf(anaKeys.publicKey), requestId)
        mom.node.originate(mom.factory.checkinRequest(anaKeys.keyId, sealedRequest, T0, id = requestId), T0)

        MeshSync.encounter(mom.node, relay.node, T0 + MINUTE)
        MeshSync.encounter(relay.node, ana.node, T0 + 2 * MINUTE)

        val received = ana.node.stored().single { it.header.type == MessageType.CHECKIN_REQUEST }
        received.header.recipientKeyId.contentEquals(anaKeys.keyId) shouldBe true
        val opened = PayloadCodec.decodeCheckinRequestOrNull(PayloadSealer.openOrNull(received.envelope.encryptedPayload, anaKeys, requestId)!!)!!
        opened shouldBe request

        val responseId = UUID.randomUUID()
        val answer = CheckinResponsePayload(CheckinAnswer.OK, T0 + 3 * MINUTE, listOf(Evidence.Steps(120, T0, T0 + MINUTE, "phone")))
        val sealedAnswer = PayloadSealer.seal(PayloadCodec.encode(answer), listOf(opened.replyKey), responseId)
        ana.node.originate(ana.factory.checkinResponse(received.header, RecipientKeys.keyId(opened.replyKey), sealedAnswer, T0 + 3 * MINUTE, id = responseId), T0 + 3 * MINUTE)

        MeshSync.encounter(ana.node, relay.node, T0 + 4 * MINUTE)
        MeshSync.encounter(relay.node, mom.node, T0 + 5 * MINUTE)

        val back = mom.node.stored().single { it.header.type == MessageType.CHECKIN_RESPONSE }
        back.header.refersTo shouldBe requestId
        PayloadCodec.decodeCheckinResponseOrNull(PayloadSealer.openOrNull(back.envelope.encryptedPayload, momKeys, responseId)!!) shouldBe answer
        PayloadSealer.openOrNull(back.envelope.encryptedPayload, stranger, responseId).shouldBeNull()
    }
})
