package app.afterlight.rescue.simulation

import app.afterlight.crypto.PayloadSealer
import app.afterlight.crypto.RecipientKeys
import app.afterlight.lifesignal.Action
import app.afterlight.lifesignal.Answer
import app.afterlight.lifesignal.Assessment
import app.afterlight.lifesignal.HeartRateSample
import app.afterlight.lifesignal.LifeSignalEngine
import app.afterlight.lifesignal.ShakingEvent
import app.afterlight.lifesignal.UserAnswer
import app.afterlight.lifesignal.WellbeingInput
import app.afterlight.lifesignal.WellbeingSettings
import app.afterlight.mesh.DeliveryRecord
import app.afterlight.mesh.DeliveryState
import app.afterlight.mesh.EnvelopeFactory
import app.afterlight.mesh.MeshNode
import app.afterlight.mesh.MeshSync
import app.afterlight.mesh.MessageSigner
import app.afterlight.mesh.StoredMessage
import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.LocationSource
import app.afterlight.protocol.MessageType
import app.afterlight.protocol.PayloadCodec
import app.afterlight.protocol.SignatureVerifier
import app.afterlight.protocol.SightingPayload
import app.afterlight.protocol.SosPayload
import app.afterlight.protocol.SosTrigger
import app.afterlight.rescue.mesh.InboxItem
import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Ed25519Verify
import java.security.GeneralSecurityException
import java.util.UUID

enum class SimRole { CITIZEN, RELAY, RESCUER }

data class SimNode(val label: String, val role: SimRole, val heldMessages: Int)

enum class SimEventKind { SOS_CREATED, AUTO_SOS_CREATED, ENCOUNTER, SIGHTING_CREATED, ACK_CREATED, WATCH_READING, QUESTION_ASKED, ANSWERED, TIME_PASSED, RESET }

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

/** The wearable path: a simulated watch reading evaluated by the real LifeSignal engine. */
data class SimWellbeing(
    val reading: HeartRateSample?,
    val questionAskedAtMillis: Long?,
    val answer: UserAnswer?,
    val assessment: Assessment,
)

data class SimulationState(
    val nowMillis: Long,
    val nextStep: SimStep,
    val nodes: List<SimNode>,
    val citizenSos: DeliveryRecord?,
    val rescuerInbox: List<InboxItem>,
    val wellbeing: SimWellbeing,
    val lastEvent: SimEvent?,
    val events: List<SimEvent>,
)

/**
 * The metro scenario on one device, with the real mesh engine, real Ed25519 signatures, real HPKE
 * encryption and the real LifeSignal rules. Only the radio, the clock, GPS and the watch are
 * simulated, and the UI labels every simulated value (sos-management R9.2).
 *
 * A is Ana in a tunnel: her last GPS fix is 12 minutes old and there is no current fix.
 * B is the fixed node on platform 2: it signs a sighting when it receives her SOS.
 * C is the rescuer: it opens the SOS and sees every clue with its source and age.
 */
class MeshSimulation(private val clock: () -> Long = System::currentTimeMillis) {
    private var sequence = 0L
    private var events = listOf<SimEvent>()
    private var offsetMillis = 0L

    private lateinit var devices: List<Device>
    private val rescuerKeys = RecipientKeys.generate()
    private var citizenSosId: UUID? = null
    private var lastKnownFix: LocationFix? = null

    private var reading: HeartRateSample? = null
    private var questionAskedAt: Long? = null
    private var answer: UserAnswer? = null
    private var shaking: ShakingEvent? = null
    private val wellbeingSettings = WellbeingSettings()

    private val now: Long get() = clock() + offsetMillis

    init {
        reset()
    }

    fun reset() {
        val rescuerSigner = TinkSigner()
        val trusted = listOf(rescuerSigner.publicKey)
        devices = listOf(
            Device("A", SimRole.CITIZEN, TinkSigner(), trusted, emptyList()),
            Device("B", SimRole.RELAY, TinkSigner(), trusted, emptyList()),
            Device("C", SimRole.RESCUER, rescuerSigner, trusted, listOf(rescuerKeys.keyId)),
        )
        offsetMillis = 0
        citizenSosId = null
        // Ana got a GPS fix at the station entrance 12 minutes ago; there is none in the tunnel.
        lastKnownFix = LocationFix.of(-0.22010, -78.51230, 8, LocationSource.GNSS, now - 12 * MINUTE)
        reading = null
        questionAskedAt = null
        answer = null
        shaking = null
        events = emptyList()
        record(SimEventKind.RESET)
    }

    /** Ana presses SOS (manual trigger). */
    fun createSos() = originateSos(SosTrigger.MANUAL)

    fun encounter(first: Int, second: Int) {
        val result = MeshSync.encounter(devices[first].node, devices[second].node, now)
        record(SimEventKind.ENCOUNTER, first, second, result.sentByA, result.sentByB)
        // The platform node signs where it received each new SOS (mesh-network R9).
        val atRelay = when (RELAY) {
            first -> result.newSosAtA
            second -> result.newSosAtB
            else -> emptyList()
        }
        atRelay.forEach(::signSighting)
    }

    /** The rescuer confirms every SOS it holds that it has not acknowledged yet. */
    fun acknowledgeAll() {
        val rescuer = devices[RESCUER]
        val pending = rescuer.node.sosForMe().filterNot { rescuer.node.isAcknowledged(it.id) }
        if (pending.isEmpty()) return
        pending.forEach { rescuer.node.originate(rescuer.factory.ack(it.header, now), now) }
        record(SimEventKind.ACK_CREATED, from = RESCUER)
    }

    // --- Wearable path -----------------------------------------------------------------

    /** The simulated watch reports a low heart rate; the engine decides what to do. */
    fun watchReportsLowHeartRate() {
        reading = HeartRateSample(LOW_BPM, now, now, WATCH_SOURCE)
        answer = null
        record(SimEventKind.WATCH_READING)
        applyEngine()
    }

    fun phoneMeasuresShaking() {
        shaking = ShakingEvent(now, 2_400)
        record(SimEventKind.WATCH_READING)
    }

    fun answer(value: Answer) {
        if (questionAskedAt == null) return
        answer = UserAnswer(value, now)
        record(SimEventKind.ANSWERED)
        applyEngine()
    }

    /** Lets the countdown run out without an answer. */
    fun letCountdownEnd() {
        offsetMillis += wellbeingSettings.countdownMillis
        // The watch keeps measuring: the reading is still fresh when the countdown ends.
        reading?.let { reading = it.copy(measuredAtMillis = now, ingestedAtMillis = now) }
        record(SimEventKind.TIME_PASSED)
        applyEngine()
    }

    private fun assess(): Assessment = LifeSignalEngine.evaluate(
        WellbeingInput(
            questionAskedAtMillis = questionAskedAt,
            lastAnswer = answer,
            heartRate = listOfNotNull(reading),
            shaking = listOfNotNull(shaking),
            sosAlreadySent = citizenSosId != null,
        ),
        wellbeingSettings,
        now,
    )

    private fun applyEngine() {
        when (val action = assess().action) {
            Action.AskAreYouOk -> {
                questionAskedAt = now
                record(SimEventKind.QUESTION_ASKED)
            }
            is Action.SendSos -> originateSos(action.trigger)
            is Action.Countdown, Action.None -> Unit
        }
    }

    // --- Messages ----------------------------------------------------------------------

    private fun originateSos(trigger: SosTrigger) {
        if (citizenSosId != null) return
        val citizen = devices[CITIZEN]
        val evidence = buildList {
            reading?.let { add(Evidence.HeartRate(it.bpm, it.measuredAtMillis, it.source)) }
            shaking?.let { add(Evidence.Shaking(it.atMillis, it.peakMilliG)) }
        }
        val payload = SosPayload(trigger, "Ana", currentFix = null, lastKnownFix = lastKnownFix, evidence = evidence)
        val id = UUID.randomUUID()
        val sealed = PayloadSealer.seal(PayloadCodec.encode(payload), listOf(rescuerKeys.publicKey), id)
        citizenSosId = citizen.node.originate(citizen.factory.sos(rescuerKeys.keyId, sealed, now, id = id), now)
        record(if (trigger == SosTrigger.MANUAL) SimEventKind.SOS_CREATED else SimEventKind.AUTO_SOS_CREATED, from = CITIZEN)
    }

    private fun signSighting(sos: StoredMessage) {
        val relay = devices[RELAY]
        val id = UUID.randomUUID()
        val sighting = SightingPayload(now, PLATFORM_LABEL, LocationFix.of(-0.22050, -78.51200, 5, LocationSource.FIXED_NODE, now), fixedNode = true)
        val sealed = PayloadSealer.seal(PayloadCodec.encode(sighting), listOf(rescuerKeys.publicKey), id)
        relay.node.originate(relay.factory.sighting(sos.header, sealed, now, id = id), now)
        record(SimEventKind.SIGHTING_CREATED, from = RELAY)
    }

    fun state(): SimulationState {
        val rescuer = devices[RESCUER].node
        val relay = devices[RELAY].node
        val sosId = citizenSosId
        val citizenRecord = sosId?.let { devices[CITIZEN].node.deliveryOf(it) }
        val next = when {
            sosId == null -> SimStep.SEND_SOS
            citizenRecord?.reached(DeliveryState.RECEIVED_BY_RESCUER) == true -> SimStep.DONE
            rescuer.isAcknowledged(sosId) -> if (relay.isAcknowledged(sosId)) SimStep.MEET_AB else SimStep.MEET_BC
            rescuer.sosForMe().any { it.id == sosId } -> SimStep.ACKNOWLEDGE
            relay.stored().any { it.id == sosId } -> SimStep.MEET_BC
            else -> SimStep.MEET_AB
        }
        val sightings = rescuer.stored().filter { it.header.type == MessageType.SIGHTING }.groupBy { it.header.refersTo }
        val inbox = rescuer.sosForMe().map { sos ->
            InboxItem(
                sosId = sos.id,
                createdAtMillis = sos.header.createdAtMillis,
                receivedAtMillis = sos.receivedAtMillis,
                hops = sos.envelope.hopCount,
                acknowledged = rescuer.isAcknowledged(sos.id),
                payload = PayloadSealer.openOrNull(sos.envelope.encryptedPayload, rescuerKeys, sos.id)?.let(PayloadCodec::decodeSosOrNull),
                sightings = sightings[sos.id].orEmpty().mapNotNull {
                    PayloadSealer.openOrNull(it.envelope.encryptedPayload, rescuerKeys, it.id)?.let(PayloadCodec::decodeSightingOrNull)
                },
            )
        }
        return SimulationState(
            nowMillis = now,
            nextStep = next,
            nodes = devices.map { device ->
                SimNode(device.label, device.role, device.node.stored().count { it.header.type != MessageType.CHECKIN_REQUEST && it.header.type != MessageType.CHECKIN_RESPONSE })
            },
            citizenSos = citizenRecord,
            rescuerInbox = inbox,
            wellbeing = SimWellbeing(reading, questionAskedAt, answer, assess()),
            lastEvent = events.lastOrNull(),
            events = events.reversed(),
        )
    }

    private fun record(kind: SimEventKind, from: Int = -1, to: Int = -1, sentByFirst: Int = 0, sentBySecond: Int = 0) {
        events = (events + SimEvent(++sequence, now, kind, from, to, sentByFirst, sentBySecond)).takeLast(MAX_EVENTS)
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
        const val PLATFORM_LABEL = "Platform 2, Central station (simulated)"
        const val WATCH_SOURCE = "Watch (simulated)"
        private const val LOW_BPM = 42
        private const val MINUTE = 60_000L
        private const val MAX_EVENTS = 50
    }
}
