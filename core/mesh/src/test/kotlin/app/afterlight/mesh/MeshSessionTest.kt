package app.afterlight.mesh

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.util.UUID

/** Two sessions wired back to back, as two phones over a radio link. */
private class Link(a: MeshNode, b: MeshNode) {
    private val toA = ArrayDeque<ByteArray>()
    private val toB = ArrayDeque<ByteArray>()
    val sessionA = MeshSession(a, b.name) { toB.addLast(it) }
    val sessionB = MeshSession(b, a.name) { toA.addLast(it) }

    /** Opens the link and delivers frames until both sides are quiet. */
    fun run(now: Long) {
        sessionA.start(now)
        sessionB.start(now)
        var guard = 0
        while ((toA.isNotEmpty() || toB.isNotEmpty()) && guard++ < 100) {
            toA.removeFirstOrNull()?.let { sessionA.onFrame(it, now) }
            toB.removeFirstOrNull()?.let { sessionB.onFrame(it, now) }
        }
    }
}

class MeshSessionTest : FunSpec({

    test("over framed sessions, A reaches rescuer C through B and the ACK comes back") {
        val s = Scenario()
        val sosId = s.citizen.sendSos(T0)
        Link(s.citizen.node, s.relay.node).run(T0)
        s.citizen.node.deliveryOf(sosId)!!.state shouldBe DeliveryState.RECEIVED_BY_NODE
        Link(s.relay.node, s.rescuer.node).run(T0 + MINUTE)
        val sos = s.rescuer.node.sosForMe().single()
        sos.id shouldBe sosId

        s.rescuer.node.originate(s.rescuer.factory.ack(sos.header, T0 + 2 * MINUTE), T0 + 2 * MINUTE)
        Link(s.rescuer.node, s.relay.node).run(T0 + 3 * MINUTE)
        Link(s.relay.node, s.citizen.node).run(T0 + 4 * MINUTE)
        s.citizen.node.deliveryOf(sosId)!!.state shouldBe DeliveryState.RECEIVED_BY_RESCUER
    }

    test("every frame type round-trips") {
        val s = Scenario()
        s.citizen.sendSos(T0)
        val envelopes = s.citizen.node.envelopesFor(s.citizen.node.stored().map { it.id }, T0)
        val ids = listOf(UUID.randomUUID(), UUID.randomUUID())
        val frames = listOf(
            SessionFrame.Inventory(listOf(InventoryEntry(ids[0], T0))),
            SessionFrame.Request(ids),
            SessionFrame.Receipts(ids),
        )
        frames.forEach { SessionCodec.decodeOrNull(SessionCodec.encode(it)) shouldBe it }
        val decoded = SessionCodec.decodeOrNull(SessionCodec.encode(SessionFrame.Envelopes(envelopes))) as SessionFrame.Envelopes
        decoded.envelopes.map { it.headerBytes.toList() } shouldBe envelopes.map { it.headerBytes.toList() }
    }

    test("property: random bytes are ignored and never crash a session") {
        val s = Scenario()
        val session = MeshSession(s.relay.node, "attacker") { }
        checkAll(500, Arb.byteArray(Arb.int(0..200), Arb.byte())) { junk ->
            session.onFrame(junk, T0).shouldBeNull()
        }
    }

    test("property: every truncation of a valid frame is rejected") {
        val s = Scenario()
        s.citizen.sendSos(T0)
        val bytes = SessionCodec.encode(SessionFrame.Envelopes(s.citizen.node.envelopesFor(s.citizen.node.stored().map { it.id }, T0)))
        for (length in 0 until bytes.size) SessionCodec.decodeOrNull(bytes.copyOf(length)).shouldBeNull()
    }
})
