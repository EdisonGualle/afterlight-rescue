package app.afterlight.mesh

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.util.UUID
import kotlin.random.Random

class MeshNodeTest : FunSpec({

    test("decisive demo: A reaches rescuer C through B without ever meeting C, and the ACK comes back") {
        val s = Scenario()
        val sosId = s.citizen.sendSos(T0)
        s.citizen.node.deliveryOf(sosId)!!.state shouldBe DeliveryState.SAVED

        MeshSync.encounter(s.citizen.node, s.relay.node, T0 + MINUTE)
        s.citizen.node.deliveryOf(sosId)!!.state shouldBe DeliveryState.RECEIVED_BY_NODE

        MeshSync.encounter(s.relay.node, s.rescuer.node, T0 + 2 * MINUTE)
        val received = s.rescuer.node.sosForMe().single()
        received.id shouldBe sosId
        received.envelope.hopCount shouldBe 2

        s.rescuer.node.originate(s.rescuer.factory.ack(received.header, T0 + 3 * MINUTE), T0 + 3 * MINUTE)
        MeshSync.encounter(s.rescuer.node, s.relay.node, T0 + 4 * MINUTE)
        MeshSync.encounter(s.relay.node, s.citizen.node, T0 + 5 * MINUTE)

        val record = s.citizen.node.deliveryOf(sosId).shouldNotBeNull()
        record.state shouldBe DeliveryState.RECEIVED_BY_RESCUER
        record.events.map { it.state } shouldContainExactly
            listOf(DeliveryState.SAVED, DeliveryState.RECEIVED_BY_NODE, DeliveryState.RECEIVED_BY_RESCUER)
        record.events[1].via shouldBe "B"
    }

    test("vaccine: after a trusted ACK the relay drops the SOS and stops offering it") {
        val s = Scenario()
        val sosId = s.citizen.sendSos(T0)
        MeshSync.encounter(s.citizen.node, s.relay.node, T0)
        MeshSync.encounter(s.relay.node, s.rescuer.node, T0)
        val sos = s.rescuer.node.sosForMe().single()
        s.rescuer.node.originate(s.rescuer.factory.ack(sos.header, T0), T0)

        MeshSync.encounter(s.rescuer.node, s.relay.node, T0 + MINUTE)

        s.relay.node.inventory(T0 + MINUTE).map { it.id }.contains(sosId) shouldBe false
        s.relay.node.storedIds().contains(sosId) shouldBe false
        s.relay.node.isAcknowledged(sosId) shouldBe true
    }

    test("the rescuer keeps an acknowledged SOS in its inbox and stops forwarding it") {
        val s = Scenario()
        val sosId = s.citizen.sendSos(T0)
        MeshSync.encounter(s.citizen.node, s.relay.node, T0)
        MeshSync.encounter(s.relay.node, s.rescuer.node, T0)
        val sos = s.rescuer.node.sosForMe().single()

        s.rescuer.node.originate(s.rescuer.factory.ack(sos.header, T0), T0)

        s.rescuer.node.sosForMe().map { it.id } shouldContainExactly listOf(sosId)
        s.rescuer.node.isAcknowledged(sosId) shouldBe true
        s.rescuer.node.inventory(T0).map { it.id }.contains(sosId) shouldBe false
    }

    test("an ACK from an untrusted key is carried but neither cures the SOS nor confirms delivery") {
        val s = Scenario()
        val sosId = s.citizen.sendSos(T0)
        MeshSync.encounter(s.citizen.node, s.relay.node, T0)
        val impostor = TestDevice("X", trustedRescuerKeys = emptyList())
        val sosHeader = s.relay.node.stored().single { it.id == sosId }.header
        impostor.node.originate(impostor.factory.ack(sosHeader, T0), T0)

        MeshSync.encounter(impostor.node, s.relay.node, T0 + MINUTE)
        MeshSync.encounter(s.relay.node, s.citizen.node, T0 + 2 * MINUTE)

        s.relay.node.isAcknowledged(sosId) shouldBe false
        s.relay.node.inventory(T0 + 2 * MINUTE).map { it.id }.contains(sosId) shouldBe true
        s.citizen.node.deliveryOf(sosId)!!.state shouldBe DeliveryState.RECEIVED_BY_NODE
    }

    test("property: receiving the same batch any number of times leaves the same stored state") {
        checkAll(20, Arb.int(1..6), Arb.int(1..5)) { messageCount, repeats ->
            val s = Scenario()
            repeat(messageCount) { s.citizen.sendSos(T0) }
            val batch = s.citizen.node.envelopesFor(s.citizen.node.inventory(T0).map { it.id }, T0)

            s.relay.node.receive(batch, "A", T0)
            val afterFirst = s.relay.node.stored().map { it.id to it.envelope.hopCount }.toSet()
            repeat(repeats) { s.relay.node.receive(batch, "A", T0) }

            s.relay.node.stored().map { it.id to it.envelope.hopCount }.toSet() shouldBe afterFirst
        }
    }

    test("property: hopCount never exceeds maxHops along a chain of any length") {
        checkAll(20, Arb.int(1..6), Arb.int(2..12)) { maxHops, chainLength ->
            val trusted = emptyList<ByteArray>()
            val chain = (0 until chainLength).map { TestDevice("N$it", trusted) }
            val sosId = chain.first().sendSos(T0, maxHops = maxHops)
            chain.zipWithNext().forEach { (a, b) -> MeshSync.encounter(a.node, b.node, T0) }

            chain.forEach { device ->
                device.node.stored().forEach { it.envelope.hopCount shouldBeLessThanOrEqual it.header.maxHops }
            }
            // The message travels exactly maxHops hops, then stops.
            val holders = chain.count { sosId in it.node.storedIds() }
            holders shouldBe minOf(chainLength, maxHops + 1)
        }
    }

    test("property: an expired message is never forwarded and is purged") {
        checkAll(20, Arb.long(1L..120L)) { ttlMinutes: Long ->
            val s = Scenario()
            val sosId = s.citizen.sendSos(T0, ttl = ttlMinutes * MINUTE)
            val afterExpiry = T0 + ttlMinutes * MINUTE

            s.citizen.node.inventory(afterExpiry).shouldBeEmpty()
            s.citizen.node.envelopesFor(listOf(sosId), afterExpiry).shouldBeEmpty()
            MeshSync.encounter(s.citizen.node, s.relay.node, afterExpiry)
            s.relay.node.storedIds().contains(sosId) shouldBe false

            s.citizen.node.purgeExpired(afterExpiry)
            s.citizen.node.storedIds().contains(sosId) shouldBe false
            s.citizen.node.deliveryOf(sosId)!!.state shouldBe DeliveryState.EXPIRED
        }
    }

    test("property: inventory sync converges on any connected random graph") {
        checkAll(25, Arb.int(2..8), Arb.long()) { nodeCount, seed ->
            val random = Random(seed)
            val devices = (0 until nodeCount).map { TestDevice("N$it", emptyList()) }
            // Random spanning tree plus extra random edges keeps the graph connected.
            val edges = mutableSetOf<Pair<Int, Int>>()
            for (i in 1 until nodeCount) edges += random.nextInt(i) to i
            repeat(nodeCount) {
                val a = random.nextInt(nodeCount)
                val b = random.nextInt(nodeCount)
                if (a != b) edges += minOf(a, b) to maxOf(a, b)
            }
            val messageIds = (0 until random.nextInt(1, 6)).map { devices[random.nextInt(nodeCount)].sendSos(T0) }.toSet()

            // Each round meets every edge once in random order; nodeCount rounds cover the diameter.
            repeat(nodeCount) {
                edges.shuffled(random).forEach { (a, b) -> MeshSync.encounter(devices[a].node, devices[b].node, T0) }
            }

            devices.forEach { it.node.storedIds() shouldBe messageIds }
        }
    }

    test("storage cap evicts other nodes' messages first and never evicts own unexpired messages") {
        val limits = MeshLimits(maxStoredMessages = 3, maxMessagesPerOrigin = 50)
        val relay = TestDevice("R", emptyList(), limits = limits)
        val own = relay.sendSos(T0)
        val other = TestDevice("O", emptyList())
        repeat(5) { other.sendSos(T0) }

        MeshSync.encounter(other.node, relay.node, T0)

        relay.node.stored().size shouldBe 3
        relay.node.storedIds().contains(own) shouldBe true
    }

    test("per-origin rate limit rejects floods from a single pseudonym") {
        val limits = MeshLimits(maxMessagesPerOrigin = 2)
        val relay = TestDevice("R", emptyList(), limits = limits)
        val flooder = TestDevice("F", emptyList())
        repeat(5) { flooder.sendSos(T0) }
        val batch = flooder.node.envelopesFor(flooder.node.inventory(T0).map { it.id }, T0)

        val outcome = relay.node.receive(batch, "F", T0)

        outcome.accepted shouldBe 2
        outcome.rejected[MeshRejection.RATE_LIMITED.name] shouldBe 3
    }

    test("a tampered envelope is rejected and not stored") {
        val s = Scenario()
        s.citizen.sendSos(T0)
        val envelope = s.citizen.node.envelopesFor(s.citizen.node.inventory(T0).map { it.id }, T0).single()
        val payload = envelope.encryptedPayload.also { it[0] = (it[0] + 1).toByte() }
        val tampered = app.afterlight.protocol.Envelope(envelope.headerBytes, payload, envelope.signature, envelope.hopCount)

        val outcome = s.relay.node.receive(listOf(tampered), "A", T0)

        outcome.accepted shouldBe 0
        outcome.rejected["INVALID_SIGNATURE"] shouldBe 1
        s.relay.node.stored().shouldBeEmpty()
    }

    test("originate refuses an invalid own message") {
        val device = TestDevice("A", emptyList())
        val expired = device.factory.sos(RESCUER_KEY_ID, ByteArray(4), T0 - 2 * 60 * MINUTE, ttlMillis = MINUTE)
        val result = runCatching { device.node.originate(expired, T0) }
        result.isFailure shouldBe true
    }

    test("an id never seen before is wanted; a seen id or an expired entry is not") {
        val device = TestDevice("A", trustedRescuerKeys = emptyList())
        val seen = device.sendSos(T0)
        val fresh = UUID.randomUUID()
        device.node.missingFrom(listOf(InventoryEntry(fresh, T0 + MINUTE)), T0) shouldContainExactly listOf(fresh)
        device.node.missingFrom(listOf(InventoryEntry(seen, T0 + MINUTE)), T0).shouldBeEmpty()
        device.node.missingFrom(listOf(InventoryEntry(fresh, T0 - 1)), T0).shouldBeEmpty()
    }
})

private infix fun Int.shouldBeLessThanOrEqual(other: Int) {
    if (this > other) throw AssertionError("expected $this <= $other")
}
