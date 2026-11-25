package app.afterlight.rescue.simulation

import app.afterlight.mesh.DeliveryRecord
import app.afterlight.mesh.EnvelopeFactory
import app.afterlight.mesh.MeshNode
import app.afterlight.mesh.MeshSync
import app.afterlight.mesh.MessageSigner
import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.MessageType
import app.afterlight.protocol.SignatureVerifier
import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Ed25519Verify
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.UUID

enum class SimRole { CITIZEN, RELAY, RESCUER }

data class SimNode(val label: String, val role: SimRole, val heldMessages: Int)

data class SimInboxItem(val sosId: UUID, val from: String, val receivedAtMillis: Long, val hops: Int, val acknowledged: Boolean)

enum class SimEventKind { SOS_CREATED, ENCOUNTER, ACK_CREATED, RESET }

data class SimEvent(
    val sequence: Long,
    val atMillis: Long,
    val kind: SimEventKind,
    val from: Int = -1,
    val to: Int = -1,
    val sentByFirst: Int = 0,
    val sentBySecond: Int = 0,
)

/** The action that moves the demo forward. Guides the user; every button stays usable. */
enum class SimStep { SEND_SOS, MEET_AB, MEET_BC, ACKNOWLEDGE, DONE }

data class SimulationState(
    val nextStep: SimStep,
    val nodes: List<SimNode>,
    val citizenSos: DeliveryRecord?,
    val rescuerInbox: List<SimInboxItem>,
    val lastEvent: SimEvent?,
    val events: List<SimEvent>,
)

/**
 * Three virtual phones on one device running the real mesh engine with real Ed25519 signatures.
 * Only the radio is simulated: an "encounter" runs the same sync session the phones run over
 * Nearby Connections. The UI must always label this as a simulation.
 */
class MeshSimulation(private val clock: () -> Long = System::currentTimeMillis) {
    private val random = SecureRandom()
    private var sequence = 0L
    private var events = listOf<SimEvent>()

    private lateinit var devices: List<Device>
    private var citizenSosId: UUID? = null

    init {
        reset()
    }

    fun reset() {
        val rescuerSigner = TinkSigner()
        val trusted = listOf(rescuerSigner.publicKey)
        devices = listOf(
            Device("A", SimRole.CITIZEN, TinkSigner(), trusted, emptyList()),
            Device("B", SimRole.RELAY, TinkSigner(), trusted, emptyList()),
            Device("C", SimRole.RESCUER, rescuerSigner, trusted, listOf(RESCUER_KEY_ID)),
        )
        citizenSosId = null
        events = emptyList()
        record(SimEventKind.RESET)
    }

    /** The citizen creates one SOS. Its payload is random bytes standing in for ciphertext. */
    fun createSos() {
        if (citizenSosId != null) return
        val now = clock()
        val citizen = devices[CITIZEN]
        val payload = ByteArray(PAYLOAD_SIZE).also(random::nextBytes)
        citizenSosId = citizen.node.originate(citizen.factory.sos(RESCUER_KEY_ID, payload, now), now)
        record(SimEventKind.SOS_CREATED, from = CITIZEN)
    }

    fun encounter(first: Int, second: Int) {
        val result = MeshSync.encounter(devices[first].node, devices[second].node, clock())
        record(SimEventKind.ENCOUNTER, first, second, result.sentByA, result.sentByB)
    }

    /** The rescuer confirms every SOS it holds that it has not acknowledged yet. */
    fun acknowledgeAll() {
        val rescuer = devices[RESCUER]
        val pending = rescuer.node.sosForMe().filterNot { rescuer.node.isAcknowledged(it.id) }
        if (pending.isEmpty()) return
        val now = clock()
        pending.forEach { rescuer.node.originate(rescuer.factory.ack(it.header, now), now) }
        record(SimEventKind.ACK_CREATED, from = RESCUER)
    }

    fun state(): SimulationState {
        val rescuer = devices[RESCUER].node
        val relay = devices[RELAY].node
        val sosId = citizenSosId
        val citizenRecord = sosId?.let { devices[CITIZEN].node.deliveryOf(it) }
        val next = when {
            sosId == null -> SimStep.SEND_SOS
            citizenRecord?.reached(app.afterlight.mesh.DeliveryState.RECEIVED_BY_RESCUER) == true -> SimStep.DONE
            rescuer.isAcknowledged(sosId) -> if (relay.isAcknowledged(sosId)) SimStep.MEET_AB else SimStep.MEET_BC
            rescuer.sosForMe().any { it.id == sosId } -> SimStep.ACKNOWLEDGE
            relay.stored().any { it.id == sosId } -> SimStep.MEET_BC
            else -> SimStep.MEET_AB
        }
        return SimulationState(
            nextStep = next,
            nodes = devices.map { device ->
                SimNode(device.label, device.role, device.node.stored().count { it.header.type == MessageType.SOS || it.header.type == MessageType.ACK })
            },
            citizenSos = citizenRecord,
            rescuerInbox = rescuer.sosForMe().map {
                SimInboxItem(it.id, it.header.originPseudonym.decodeToString(), it.receivedAtMillis, it.envelope.hopCount, rescuer.isAcknowledged(it.id))
            },
            lastEvent = events.lastOrNull(),
            events = events.reversed(),
        )
    }

    private fun record(kind: SimEventKind, from: Int = -1, to: Int = -1, sentByFirst: Int = 0, sentBySecond: Int = 0) {
        events = (events + SimEvent(++sequence, clock(), kind, from, to, sentByFirst, sentBySecond)).takeLast(MAX_EVENTS)
    }

    private class Device(
        val label: String,
        val role: SimRole,
        signer: TinkSigner,
        trusted: List<ByteArray>,
        recipientIds: List<ByteArray>,
    ) {
        val factory = EnvelopeFactory(signer) { label.toByteArray(Charsets.US_ASCII) }
        val node = MeshNode(label, EnvelopeValidator(TinkVerifier), trustedRescuerKeys = trusted, ownRecipientKeyIds = recipientIds)
    }

    private class TinkSigner : MessageSigner {
        private val keyPair = Ed25519Sign.KeyPair.newKeyPair()
        private val signer = Ed25519Sign(keyPair.privateKey)
        override val publicKey: ByteArray get() = keyPair.publicKey.copyOf()
        override fun sign(data: ByteArray): ByteArray = signer.sign(data)
    }

    private object TinkVerifier : SignatureVerifier {
        override fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean = try {
            Ed25519Verify(publicKey).verify(signature, message)
            true
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    companion object {
        const val CITIZEN = 0
        const val RELAY = 1
        const val RESCUER = 2
        private val RESCUER_KEY_ID = "SIM-RESCUE".toByteArray(Charsets.US_ASCII)
        private const val PAYLOAD_SIZE = 256
        private const val MAX_EVENTS = 50
    }
}
