package app.afterlight.rescue.mesh

import android.content.Context
import app.afterlight.crypto.PayloadSealer
import app.afterlight.crypto.RecipientKeys
import app.afterlight.lifesignal.Answer
import app.afterlight.lifesignal.HeartRateSample
import app.afterlight.lifesignal.WellbeingSettings
import app.afterlight.lifesignal.WellbeingStatus
import app.afterlight.mesh.DeliveryRecord
import app.afterlight.mesh.DeliveryState
import app.afterlight.mesh.EnvelopeFactory
import app.afterlight.mesh.MeshNode
import app.afterlight.mesh.MeshSession
import app.afterlight.mesh.StoredMessage
import app.afterlight.protocol.CheckinAnswer
import app.afterlight.protocol.CheckinRequestPayload
import app.afterlight.protocol.CheckinResponsePayload
import app.afterlight.protocol.Envelope
import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.MessageType
import app.afterlight.protocol.PayloadCodec
import app.afterlight.protocol.RegistrationContact
import app.afterlight.protocol.SignatureVerifier
import app.afterlight.protocol.SightingPayload
import app.afterlight.protocol.SosPayload
import app.afterlight.protocol.SosTrigger
import app.afterlight.rescue.data.AppSettings
import app.afterlight.rescue.data.Person
import app.afterlight.rescue.data.Role
import app.afterlight.rescue.data.SqliteMessageStore
import app.afterlight.rescue.data.isE164
import app.afterlight.rescue.data.truncateUtf8
import app.afterlight.rescue.gateway.ConnectivityWatcher
import app.afterlight.rescue.gateway.ServerClient
import app.afterlight.rescue.gateway.answeredIds
import app.afterlight.rescue.health.HealthReader
import app.afterlight.rescue.health.HealthStatus
import app.afterlight.rescue.identity.DeviceIdentity
import app.afterlight.rescue.notify.EscalationContext
import app.afterlight.rescue.notify.EscalationPlanner
import app.afterlight.rescue.notify.EscalationState
import app.afterlight.rescue.notify.EscalationStep
import app.afterlight.rescue.notify.LocalAlerts
import app.afterlight.rescue.notify.WellbeingNotifier
import app.afterlight.rescue.sensors.LocationClues
import app.afterlight.rescue.sensors.ShakeMonitor
import app.afterlight.rescue.wellbeing.ActiveSos
import app.afterlight.rescue.wellbeing.WellbeingController
import app.afterlight.rescue.wellbeing.WellbeingEffect
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.google.crypto.tink.subtle.Ed25519Verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors

data class PeerInfo(val endpointId: String, val name: String, val connected: Boolean)

/**
 * One SOS this device can open: addressed to its key (rescuer) or sealed to it as a paired person
 * (family). [payload] is null if it could not be opened. [fromPerson] is the paired name, if any.
 */
data class InboxItem(
    val sosId: UUID,
    val createdAtMillis: Long,
    val receivedAtMillis: Long,
    val hops: Int,
    val acknowledged: Boolean,
    val payload: SosPayload?,
    val sightings: List<SightingPayload>,
    val fromPerson: String? = null,
)

/** Real-mode watch monitoring state for the UI. */
data class WellbeingUi(
    val enabled: Boolean = false,
    val health: HealthStatus = HealthStatus.UNAVAILABLE,
    val permitted: Boolean = false,
    val latest: HeartRateSample? = null,
    val questionAskedAtMillis: Long? = null,
    val questionOpen: Boolean = false,
    val status: WellbeingStatus = WellbeingStatus.UNCONFIRMED,
    /** False when "Are you OK?" cannot be shown; then no automatic SOS is ever sent. */
    val canAsk: Boolean = true,
)

/** What a paired person last answered to "Are you OK?", if asked. */
data class PersonStatus(val name: String, val fingerprint: String, val askedAtMillis: Long?, val answer: CheckinResponsePayload?)

/** An "Are you OK?" waiting for this person's answer. [known] is true when the asker is a paired person. */
data class IncomingCheckin(val requestId: UUID, val fromName: String, val known: Boolean, val askedAtMillis: Long)

/** Problems shown to the user instead of crashing (codes, never contents). */
enum class RuntimeProblem { SOS_FAILED, ACK_FAILED, KEYS_WERE_RESET, NO_E164_CONTACTS, CHECKIN_FAILED, UNEXPECTED }

data class MeshUiState(
    val running: Boolean = false,
    val localName: String = "",
    val peers: List<PeerInfo> = emptyList(),
    val ownSosId: UUID? = null,
    val ownSos: DeliveryRecord? = null,
    val ownSosReadableByRescuer: Boolean = false,
    /** Seconds left before the SOS is created, or null when no countdown runs. */
    val sosCountdown: Int? = null,
    val inbox: List<InboxItem> = emptyList(),
    val carried: Int = 0,
    /** When the server answered for [ownSosId]. Kept in memory only, so null after a restart. */
    val ownSosUploadedAtMillis: Long? = null,
    val registrationStatus: String? = null,
    val problem: RuntimeProblem? = null,
    val wellbeing: WellbeingUi = WellbeingUi(),
    val people: List<PersonStatus> = emptyList(),
    val incomingCheckins: List<IncomingCheckin> = emptyList(),
    val escalation: EscalationState? = null,
    /** Identifiers and counts only, never message contents (security-privacy R5.2). */
    val events: List<String> = emptyList(),
)

/**
 * Real mode: the mesh engine over Nearby Connections, persisted in SQLite, with this device's keys,
 * plus the watch wellbeing loop, the direct SMS/call escalation and family check-ins.
 *
 * Threading: everything that touches [MeshNode] or the store runs on one "mesh" thread, because the
 * engine is not thread-safe; radio callbacks and receivers only post work to it. HTTP runs on a
 * separate "io" thread so a slow server never stalls the radio. No exception escapes: failures are
 * logged and shown as a [RuntimeProblem].
 */
class MeshRuntime(
    context: Context,
    private val settings: AppSettings,
    private val identity: DeviceIdentity,
    private val store: SqliteMessageStore,
) {
    private val appContext = context.applicationContext
    private val crashGuard = CoroutineExceptionHandler { _, error -> report(RuntimeProblem.UNEXPECTED, error) }
    private val meshDispatcher = Executors.newSingleThreadExecutor { Thread(it, "afterlight-mesh") }.asCoroutineDispatcher()
    private val ioDispatcher = Executors.newSingleThreadExecutor { Thread(it, "afterlight-io") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + meshDispatcher + crashGuard)
    private val client = Nearby.getConnectionsClient(appContext)
    private val validator = EnvelopeValidator(TinkVerifier)
    private val factory = EnvelopeFactory(identity.signer) { identity.currentPseudonym(System.currentTimeMillis()) }
    private val server = ServerClient { settings.serverUrl }
    private val random = SecureRandom()
    private val wellbeingSettings = WellbeingSettings()
    private val wellbeing = WellbeingController(wellbeingSettings)

    val location = LocationClues(appContext, settings)
    val health = HealthReader(appContext)
    private val shake = ShakeMonitor(appContext)
    private val connectivity = ConnectivityWatcher(appContext) { launchSafe { uploadPending(force = true) } }

    // Mesh-thread state. `node` is created on the mesh thread, which runs tasks in order.
    private lateinit var node: MeshNode
    private val sessions = HashMap<String, MeshSession>()
    private val discovered = HashMap<String, String>()
    private val peers = LinkedHashMap<String, PeerInfo>()
    private val connecting = HashSet<String>()
    private val lastAttempt = HashMap<String, Long>()
    private val opened = HashMap<UUID, Any>()
    private val notifiedCheckins = HashSet<UUID>()
    private var latestSamples: List<HeartRateSample> = emptyList()
    private var ticker: Job? = null
    private var countdownJob: Job? = null
    private var wellbeingDeadline: Job? = null
    private var warnedCannotAsk = false
    private var uploading = false
    private var nextUploadAt = 0L

    private val _state = MutableStateFlow(MeshUiState())
    val state: StateFlow<MeshUiState> = _state.asStateFlow()

    init {
        launchSafe {
            node = buildNode()
            if (identity.keysWereReset) _state.update { it.copy(problem = RuntimeProblem.KEYS_WERE_RESET) }
            refresh()
        }
    }

    /** Recreates the engine after pairing changes, and rebinds open links to it. */
    fun reloadTrust() = launchSafe {
        node = buildNode()
        rebindSessions()
        opened.clear()
        refresh()
    }

    fun dismissProblem() = _state.update { it.copy(problem = null) }

    fun start() = launchSafe {
        if (_state.value.running) return@launchSafe
        val name = "AL-" + (1..6).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
        _state.update { it.copy(running = true, localName = name) }
        client.startAdvertising(name, SERVICE_ID, lifecycle, AdvertisingOptions.Builder().setStrategy(STRATEGY).build())
            .addOnFailureListener { launchSafe { log("advertising failed: ${it.javaClass.simpleName}") } }
        client.startDiscovery(SERVICE_ID, discovery, DiscoveryOptions.Builder().setStrategy(STRATEGY).build())
            .addOnFailureListener { launchSafe { log("discovery failed: ${it.javaClass.simpleName}") } }
        location.start()
        shake.start()
        connectivity.start()
        ticker = scope.launch {
            while (isActive) {
                guarded { tick() }
                delay(TICK_MILLIS)
            }
        }
        log("node started as $name")
    }

    fun stop() = launchSafe {
        if (!_state.value.running) return@launchSafe
        ticker?.cancel()
        wellbeingDeadline?.cancel()
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        location.stop()
        shake.stop()
        connectivity.stop()
        sessions.clear()
        peers.clear()
        discovered.clear()
        connecting.clear()
        _state.update { it.copy(running = false, peers = emptyList()) }
        log("node stopped")
    }

    /**
     * Starts the short cancellable countdown (sos-management R1.1). It lives here, not in the UI,
     * so rotating the phone, switching tabs or turning the screen off does not lose the SOS.
     */
    fun startSosCountdown(seconds: Int = SOS_COUNTDOWN_SECONDS) = launchSafe {
        if (countdownJob?.isActive == true) return@launchSafe
        countdownJob = scope.launch {
            for (left in seconds downTo 1) {
                _state.update { it.copy(sosCountdown = left) }
                delay(1_000)
            }
            _state.update { it.copy(sosCountdown = null) }
            guarded { createSos(SosTrigger.MANUAL, emptyList()) }
        }
    }

    fun cancelSosCountdown() = launchSafe {
        countdownJob?.cancel()
        countdownJob = null
        _state.update { it.copy(sosCountdown = null) }
    }

    /** Creates an SOS at once (used by the wellbeing escalation, which has its own countdown). */
    fun sendSos(trigger: SosTrigger, extraEvidence: List<Evidence> = emptyList()) = launchSafe { createSos(trigger, extraEvidence) }

    /** Rescuer confirms receipt with a signed ACK (sos-management R3.3). */
    fun acknowledge(sosId: UUID) = launchSafe {
        try {
            val now = System.currentTimeMillis()
            val sos = store.get(sosId) ?: return@launchSafe
            node.originate(factory.ack(sos.header, now), now)
            log("ACK signed")
            pushInventory(now)
            uploadPending(force = true)
            refresh()
        } catch (e: Exception) {
            report(RuntimeProblem.ACK_FAILED, e)
        }
    }

    fun registerWithServer() = launchSafe {
        // The server accepts only E.164 numbers; local numbers still work for SMS from this phone.
        val contacts = settings.family.filter { isE164(it.phone) }
            .map { RegistrationContact(truncateUtf8(it.name, RegistrationContact.MAX_NAME_BYTES).ifBlank { it.phone }, it.phone) }
        if (contacts.isEmpty()) {
            _state.update { it.copy(problem = RuntimeProblem.NO_E164_CONTACTS) }
            return@launchSafe
        }
        val name = settings.displayName.ifBlank { "AFTERLIGHT user" }
        val status = withContext(ioDispatcher) {
            runCatching { server.register(identity.signer, name, contacts) }.getOrElse { "FAILED (${it.javaClass.simpleName})" }
        }
        _state.update { it.copy(registrationStatus = status) }
    }

    fun eraseAll() = launchSafe {
        countdownJob?.cancel()
        wellbeingDeadline?.cancel()
        WellbeingNotifier.clearQuestion(appContext)
        store.eraseAll()
        settings.erase()
        identity.erase()
        opened.clear()
        notifiedCheckins.clear()
        latestSamples = emptyList()
        node = buildNode()
        rebindSessions()
        _state.update { MeshUiState(running = it.running, localName = it.localName, peers = it.peers) }
        refresh()
    }

    // --- Watch wellbeing (lifesignal R6) ----------------------------------------------------

    fun setWatchMonitoring(enabled: Boolean) = launchSafe {
        settings.watchMonitoring = enabled
        if (!enabled) {
            wellbeingDeadline?.cancel()
            // Turning monitoring off ends the wellbeing loop, and with it any retry. Never silently.
            if (settings.wellbeingMemory.pendingSos != null) log("watch monitoring off: the SOS that could not be created is no longer retried")
            settings.wellbeingMemory = app.afterlight.rescue.wellbeing.WellbeingMemory()
            WellbeingNotifier.clearQuestion(appContext)
        }
        wellbeingTick(System.currentTimeMillis())
    }

    /** From the UI or the notification buttons. */
    fun answerWellbeing(answer: Answer) = launchSafe {
        val now = System.currentTimeMillis()
        val (memory, effect) = wellbeing.answer(settings.wellbeingMemory, answer, latestSamples, now)
        settings.wellbeingMemory = memory
        wellbeingDeadline?.cancel()
        WellbeingNotifier.clearQuestion(appContext)
        log("wellbeing answer: ${answer.name}")
        if (effect is WellbeingEffect.CreateSos) createWellbeingSos(effect, now)
        wellbeingTick(now)
    }

    /** Debug builds only: writes a 42 bpm reading to Health Connect to demonstrate the watch path without a watch. */
    fun writeTestReading() = launchSafe {
        val ok = health.writeTestHeartRate(42)
        log(if (ok) "test reading written to Health Connect" else "test reading not allowed")
        wellbeingTick(System.currentTimeMillis())
    }

    private suspend fun wellbeingTick(now: Long) {
        if (!settings.watchMonitoring) {
            _state.update { it.copy(wellbeing = WellbeingUi(enabled = false, health = health.status())) }
            return
        }
        val status = health.status()
        val permitted = status == HealthStatus.AVAILABLE && health.hasReadPermissions()
        latestSamples = if (permitted) health.heartRateSince(Instant.ofEpochMilli(now - SAMPLE_WINDOW_MILLIS)) else emptyList()
        // Steps are evidence only and matter only after an incident. They are read from the
        // incident on, so activity after an incident older than the heart-rate window still counts.
        val incident = wellbeing.incidentAt(settings.wellbeingMemory, activeOwnSos())
        val steps = if (permitted && incident != null) health.stepsSince(Instant.ofEpochMilli(maxOf(incident, now - MAX_STEPS_LOOKBACK_MILLIS))) else emptyList()
        val canAsk = WellbeingNotifier.canAsk(appContext)
        if (canAsk) warnedCannotAsk = false
        // Read after the last suspension: an answer or a failed SOS that another task saved while
        // this one waited for Health Connect is never overwritten by an older copy.
        val sos = activeOwnSos()
        val step = wellbeing.evaluate(settings.wellbeingMemory, latestSamples, steps, sos, canAsk, now)
        settings.wellbeingMemory = step.memory
        when (val effect = step.effect) {
            WellbeingEffect.CannotAsk -> {
                wellbeingDeadline?.cancel()
                WellbeingNotifier.clearQuestion(appContext)
                // Once per episode: the effect repeats on every tick while the reading stays out of range.
                if (!warnedCannotAsk) log("watch reading out of range, but notifications are off: no question, no automatic SOS")
                warnedCannotAsk = true
            }
            WellbeingEffect.ShowQuestion -> {
                log("watch reading out of range: asking \"Are you OK?\"")
                WellbeingNotifier.showQuestion(appContext, wellbeingSettings.countdownMillis / 1000)
                scheduleWellbeingDeadline()
            }
            is WellbeingEffect.UpdateCountdown -> WellbeingNotifier.showQuestion(appContext, effect.secondsLeft)
            is WellbeingEffect.CreateSos -> {
                WellbeingNotifier.clearQuestion(appContext)
                log(if (effect.retry) "retrying the ${effect.trigger} SOS that could not be created" else "no answer: automatic SOS")
                createWellbeingSos(effect, now)
            }
            WellbeingEffect.None -> if (!wellbeing.questionOpen(step.memory, ownSosActive())) WellbeingNotifier.clearQuestion(appContext)
        }
        val memory = settings.wellbeingMemory
        _state.update {
            it.copy(
                wellbeing = WellbeingUi(
                    enabled = true,
                    health = status,
                    permitted = permitted,
                    latest = latestSamples.maxByOrNull { s -> s.measuredAtMillis },
                    questionAskedAtMillis = memory.questionAskedAtMillis,
                    questionOpen = wellbeing.questionOpen(memory, ownSosActive()),
                    status = step.assessment.status,
                    canAsk = canAsk,
                ),
            )
        }
    }

    /** An SOS the wellbeing loop decided on. If it cannot be created, it stays pending and the next tick retries it. */
    private fun createWellbeingSos(effect: WellbeingEffect.CreateSos, now: Long) {
        if (createSos(effect.trigger, effect.evidence)) return
        settings.wellbeingMemory = wellbeing.sosFailed(settings.wellbeingMemory, effect, now)
        if (!effect.retry) log("SOS kept pending: retried on the next tick")
    }

    /** Re-evaluates exactly when the countdown ends, instead of waiting for the next tick. */
    private fun scheduleWellbeingDeadline() {
        wellbeingDeadline?.cancel()
        wellbeingDeadline = scope.launch {
            delay(wellbeingSettings.countdownMillis + 1_000)
            guarded { wellbeingTick(System.currentTimeMillis()) }
        }
    }

    // --- Direct escalation from this phone (sos-management R8.2, R8.3) ----------------------

    /** Radio result of an escalation SMS, from SmsSentReceiver. */
    fun onSmsResult(sosId: String, sent: Boolean) = launchSafe {
        val state = settings.escalation?.takeIf { it.sosId == sosId } ?: return@launchSafe
        if (sent && !state.smsSent) {
            settings.escalation = state.copy(smsSent = true)
            log("the network confirmed sending at least one SMS to a contact; delivery is not confirmed")
            escalationTick(System.currentTimeMillis())
        } else if (!sent) {
            log("SMS not sent yet (no signal?); will retry")
        }
        _state.update { it.copy(escalation = settings.escalation) }
    }

    private fun escalationTick(now: Long) {
        val id = settings.ownSosId?.toString() ?: return
        var state = settings.escalation?.takeIf { it.sosId == id } ?: EscalationState(id)
        val family = settings.family
        val context = EscalationContext(
            sosActive = ownSosActive(),
            trigger = settings.ownSosTrigger ?: SosTrigger.MANUAL,
            familyContacts = family.size,
            canSendSms = LocalAlerts.canSendSms(appContext),
            canCall = LocalAlerts.canCall(appContext),
            nowMillis = now,
            testReadingOnly = settings.ownSosTestReadingOnly,
        )
        when (EscalationPlanner.next(state, context)) {
            EscalationStep.SEND_SMS -> {
                val text = LocalAlerts.smsText(
                    appContext,
                    context.trigger,
                    settings.displayName,
                    settings.ownSosCreatedAt ?: now,
                    LocalAlerts.emergencyNumber(appContext, settings),
                    location.lastKnownFix(),
                )
                val handed = LocalAlerts.sendSmsInBackground(appContext, family, text, id)
                state = state.copy(lastSmsAttemptMillis = now)
                log(if (handed) "SMS to ${family.size} contacts handed to the radio" else "SMS could not be handed to the radio")
            }
            EscalationStep.PLACE_CALL -> {
                val placed = LocalAlerts.placeCallInBackground(appContext, family.first())
                // Called once per SOS even if it failed, so the phone never loops on calls.
                state = state.copy(callPlaced = true)
                log(if (placed) "calling the first contact on speaker" else "call could not be placed")
            }
            EscalationStep.NONE -> Unit
        }
        settings.escalation = state
        _state.update { it.copy(escalation = state) }
    }

    // --- Family check-ins -------------------------------------------------------------------

    /** Sends "Are you OK?" to a paired person over the mesh. */
    fun askPerson(person: Person) = launchSafe {
        try {
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID()
            val name = truncateUtf8(settings.displayName.ifBlank { "Someone" }, SosPayload.MAX_NAME_BYTES)
            val payload = CheckinRequestPayload(name, now, identity.recipientKeys.publicKey)
            val sealed = PayloadSealer.seal(PayloadCodec.encode(payload), listOf(person.pairing.recipientKey), id)
            node.originate(factory.checkinRequest(person.pairing.recipientKeyId, sealed, now, id = id), now)
            log("check-in sent")
            pushInventory(now)
            refresh()
        } catch (e: Exception) {
            report(RuntimeProblem.CHECKIN_FAILED, e)
        }
    }

    /** This person's answer to a check-in. "I need help" also creates an SOS. */
    fun answerCheckin(requestId: UUID, answer: CheckinAnswer) = launchSafe {
        try {
            val now = System.currentTimeMillis()
            val request = store.get(requestId) ?: return@launchSafe
            val opened = open(request) { PayloadCodec.decodeCheckinRequestOrNull(it) } ?: return@launchSafe
            val evidence = latestSamples.maxByOrNull { it.measuredAtMillis }
                ?.let { listOf<Evidence>(Evidence.HeartRate(it.bpm.coerceIn(0, Evidence.MAX_BPM), it.measuredAtMillis, truncateUtf8(it.source, Evidence.MAX_SOURCE_BYTES))) }
                .orEmpty()
            val id = UUID.randomUUID()
            val sealed = PayloadSealer.seal(PayloadCodec.encode(CheckinResponsePayload(answer, now, evidence)), listOf(opened.replyKey), id)
            node.originate(factory.checkinResponse(request.header, RecipientKeys.keyId(opened.replyKey), sealed, now, id = id), now)
            log("check-in answered: ${answer.name}")
            if (answer == CheckinAnswer.NEED_HELP) createSos(SosTrigger.MANUAL, evidence)
            pushInventory(now)
            refresh()
        } catch (e: Exception) {
            report(RuntimeProblem.CHECKIN_FAILED, e)
        }
    }

    // --- SOS ---------------------------------------------------------------------------------

    /**
     * Creates this person's SOS unless one is already active. Returns true when one is active after
     * the call, false when it could not be created (reported as SOS_FAILED).
     */
    private fun createSos(trigger: SosTrigger, extraEvidence: List<Evidence>): Boolean {
        try {
            val now = System.currentTimeMillis()
            // The relay tick purges expired messages, but it does not run while the relay is off:
            // without this, an expired SOS would still count as active and block a new one.
            node.purgeExpired(now)
            if (ownSosActive()) {
                log("SOS already active")
                return sosCreatedOrActive()
            }
            val evidence = buildList {
                addAll(extraEvidence)
                shake.lastShaking?.takeIf { now - it.first <= SHAKING_WINDOW_MILLIS }?.let { add(Evidence.Shaking(it.first, it.second)) }
            }.take(SosPayload.MAX_EVIDENCE)
            val name = truncateUtf8(settings.displayName, SosPayload.MAX_NAME_BYTES)
            val payload = SosPayload(trigger, name, location.currentFix(now), location.lastKnownFix(), evidence)
            val rescuer = settings.rescuer
            // Without a paired rescuer the SOS still travels, and phones with a server set still
            // upload it. It is sealed to this device and to paired people. The UI says so.
            val primaryKey = rescuer?.recipientKey ?: identity.recipientKeys.publicKey
            val primaryKeyId = rescuer?.recipientKeyId ?: identity.recipientKeys.keyId
            val recipients = (listOf(primaryKey) + settings.people.map { it.pairing.recipientKey })
                .distinctBy { it.toList() }
                .take(PayloadSealer.MAX_RECIPIENTS)
            val id = UUID.randomUUID()
            val sealed = PayloadSealer.seal(PayloadCodec.encode(payload), recipients, id)
            node.originate(factory.sos(primaryKeyId, sealed, now, id = id), now)
            val testReadingOnly = EscalationPlanner.testReadingOnly(trigger, evidence)
            settings.rememberOwnSos(id, trigger, now, testReadingOnly)
            // A server answer for an earlier SOS says nothing about this one.
            _state.update { it.copy(ownSosUploadedAtMillis = null) }
            settings.escalation = EscalationState(id.toString())
            log("SOS saved ($trigger), sealed for ${recipients.size} recipients")
            if (testReadingOnly) log("automatic SOS from the simulated test reading only: contacts are not texted or called")
            pushInventory(now)
            uploadPending(force = true)
            escalationTick(now)
            refresh()
        } catch (e: Exception) {
            report(RuntimeProblem.SOS_FAILED, e)
        }
        // Checked after a failure too: a step after saving (for example the upload) can fail.
        return sosCreatedOrActive()
    }

    /**
     * True when this person's own SOS is active. Then nothing the wellbeing loop kept pending may
     * send another one, so that is cleared, even if this SOS is acknowledged before the next tick.
     */
    private fun sosCreatedOrActive(): Boolean {
        val active = runCatching { ownSosActive() }.getOrDefault(false)
        if (active) settings.wellbeingMemory = wellbeing.sosCreated(settings.wellbeingMemory)
        return active
    }

    /** This person's latest SOS while it is stored, unexpired and not yet confirmed by a rescuer. */
    private fun activeOwnSos(): ActiveSos? {
        val id = settings.ownSosId ?: return null
        val record = node.deliveryOf(id) ?: return null
        if (record.state == DeliveryState.EXPIRED || record.reached(DeliveryState.RECEIVED_BY_RESCUER)) return null
        val stored = store.get(id) ?: return null
        // The trigger is kept in settings because this phone may not be able to open its own SOS.
        return ActiveSos(stored.header.createdAtMillis, settings.ownSosTrigger ?: SosTrigger.MANUAL)
    }

    private fun ownSosActive(): Boolean = activeOwnSos() != null

    // --- Mesh plumbing -----------------------------------------------------------------

    private fun buildNode() = MeshNode(
        name = "self",
        validator = validator,
        store = store,
        trustedRescuerKeys = listOfNotNull(settings.rescuer?.signingKey),
        ownRecipientKeyIds = listOf(identity.recipientKeys.keyId),
    )

    private fun rebindSessions() {
        val now = System.currentTimeMillis()
        sessions.keys.toList().forEach { endpointId ->
            val session = newSession(endpointId, peers[endpointId]?.name ?: endpointId)
            sessions[endpointId] = session
            session.start(now)
        }
    }

    private fun newSession(endpointId: String, name: String) =
        MeshSession(node, name) { bytes -> client.sendPayload(endpointId, Payload.fromBytes(bytes)) }

    private suspend fun tick() {
        val now = System.currentTimeMillis()
        node.purgeExpired(now)
        location.start()
        retryConnections(now)
        pushInventory(now)
        uploadPending(force = false)
        escalationTick(now)
        wellbeingTick(now)
        refresh()
    }

    private fun pushInventory(now: Long) = sessions.values.forEach { it.start(now) }

    private fun onFrame(endpointId: String, bytes: ByteArray) {
        val session = sessions[endpointId] ?: return
        val now = System.currentTimeMillis()
        val outcome = store.inTransaction { session.onFrame(bytes, now) } ?: return
        if (outcome.accepted > 0) log("received ${outcome.accepted} from ${peers[endpointId]?.name}")
        outcome.newSos.forEach { createSighting(it, now) }
        if (outcome.accepted > 0) {
            pushInventory(now)
            uploadPending(force = true)
            escalationTick(now)
        }
        refresh()
    }

    /**
     * Signs a sighting for a newly received SOS (mesh-network R9). Only possible when this node knows
     * the public key the SOS is addressed to, i.e. it is paired with the same rescuer.
     */
    private fun createSighting(sos: StoredMessage, now: Long) {
        val rescuer = settings.rescuer ?: return
        if (!rescuer.recipientKeyId.contentEquals(sos.header.recipientKeyId)) return
        val fixed = settings.role == Role.FIXED_NODE
        val fix: LocationFix? = when {
            fixed -> settings.fixedNodePosition
            settings.sightingsConsent -> location.currentFix(now)?.coarsened()
            else -> return
        }
        val label = if (fixed) settings.fixedNodeLabel.ifBlank { "Fixed node" } else "Passing phone"
        try {
            val id = UUID.randomUUID()
            val sealed = PayloadSealer.seal(PayloadCodec.encode(SightingPayload(now, label, fix, fixed)), listOf(rescuer.recipientKey), id)
            node.originate(factory.sighting(sos.header, sealed, now, id = id), now)
            log("sighting signed")
        } catch (e: Exception) {
            log("sighting failed: ${e.javaClass.simpleName}")
        }
    }

    /** Reconnects to discovered peers after a failed or dropped link (mesh-network R2.4), with backoff. */
    private fun retryConnections(now: Long) {
        val local = _state.value.localName
        discovered.forEach { (endpointId, name) ->
            val linked = peers[endpointId]?.connected == true || endpointId in connecting
            val due = now - (lastAttempt[endpointId] ?: 0L) >= RETRY_MILLIS
            if (!linked && due && local < name) requestConnection(endpointId, name, now)
        }
    }

    private fun requestConnection(endpointId: String, name: String, now: Long) {
        connecting += endpointId
        lastAttempt[endpointId] = now
        client.requestConnection(_state.value.localName, endpointId, lifecycle)
            .addOnFailureListener { error ->
                launchSafe {
                    connecting -= endpointId
                    val code = (error as? com.google.android.gms.common.api.ApiException)?.statusCode
                    if (code != ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT) log("connect to $name failed: ${code ?: error.javaClass.simpleName}")
                }
            }
    }

    /**
     * Gateway role (mesh-network R10): a phone with Internet uploads what it carries, but only to
     * the server set on this phone, and only when one is set. The server stores SOS and sightings.
     * For an SOS it notifies the sender's registered contacts only if it has an SMS or push
     * provider; the demo server only writes a log. ACKs let the rescue center see what is
     * confirmed. The HTTP call runs on the io thread; after a failure it waits unless Internet just
     * appeared.
     */
    private fun uploadPending(force: Boolean) {
        val now = System.currentTimeMillis()
        if (uploading || settings.serverUrl.isBlank() || !connectivity.hasInternet()) return
        if (!force && now < nextUploadAt) return
        val pending = store.all()
            .filter { it.header.type in UPLOADED_TYPES && it.header.expiresAtMillis > now && !store.isUploaded(it.id) }
            .take(UPLOAD_BATCH)
        if (pending.isEmpty()) return
        uploading = true
        val envelopes: List<Envelope> = pending.map { it.envelope }
        scope.launch {
            val result = withContext(ioDispatcher) { runCatching { server.upload(envelopes) } }
            uploading = false
            result.onSuccess { answered ->
                val ids = answeredIds(pending.map { it.id }, answered)
                pending.filter { it.id in ids }.forEach { store.markUploaded(it.id, it.header.expiresAtMillis) }
                nextUploadAt = 0
                // "Reached the server" under the person's SOS only when the server answered for that SOS.
                if (settings.ownSosId?.let { it in ids } == true) _state.update { it.copy(ownSosUploadedAtMillis = System.currentTimeMillis()) }
                log("server answered for ${ids.size} of ${pending.size}")
            }.onFailure {
                nextUploadAt = System.currentTimeMillis() + UPLOAD_BACKOFF_MILLIS
                log("upload failed: ${it.javaClass.simpleName}")
            }
        }
    }

    private fun refresh() {
        val myKeyId = identity.recipientKeys.keyId
        val now = System.currentTimeMillis()
        val all = store.all()
        val people = settings.people
        fun personBySigner(key: ByteArray) = people.firstOrNull { it.pairing.signingKey.contentEquals(key) }?.name
        val byType = all.groupBy { it.header.type }
        val sightingsBySos = byType[MessageType.SIGHTING].orEmpty().groupBy { it.header.refersTo }

        // SOS this device can open: addressed to it, or sealed to it as a paired person.
        val inbox = byType[MessageType.SOS].orEmpty()
            .filter { !it.own && (it.header.recipientKeyId.contentEquals(myKeyId) || sealedTo(it, myKeyId)) }
            .map { sos ->
                InboxItem(
                    sos.id,
                    sos.header.createdAtMillis,
                    sos.receivedAtMillis,
                    sos.envelope.hopCount,
                    node.isAcknowledged(sos.id),
                    open(sos) { PayloadCodec.decodeSosOrNull(it) },
                    sightingsBySos[sos.id].orEmpty().mapNotNull { sighting -> open(sighting) { PayloadCodec.decodeSightingOrNull(it) } },
                    personBySigner(sos.header.senderSigningKey),
                )
            }

        // My questions to paired people and their answers.
        val myRequests = byType[MessageType.CHECKIN_REQUEST].orEmpty().filter { it.own }
        val responses = byType[MessageType.CHECKIN_RESPONSE].orEmpty().filter { !it.own && it.header.recipientKeyId.contentEquals(myKeyId) }
        val peopleStatus = people.map { person ->
            val latest = myRequests.filter { it.header.recipientKeyId.contentEquals(person.pairing.recipientKeyId) }.maxByOrNull { it.header.createdAtMillis }
            val answer = latest?.let { request ->
                responses.filter { it.header.refersTo == request.id }.firstNotNullOfOrNull { r -> open(r) { PayloadCodec.decodeCheckinResponseOrNull(it) } }
            }
            PersonStatus(person.name, person.pairing.fingerprint(), latest?.header?.createdAtMillis, answer)
        }

        // Questions waiting for my answer.
        val answered = byType[MessageType.CHECKIN_RESPONSE].orEmpty().filter { it.own }.mapNotNull { it.header.refersTo }.toSet()
        val incoming = byType[MessageType.CHECKIN_REQUEST].orEmpty()
            .filter { !it.own && it.header.recipientKeyId.contentEquals(myKeyId) && it.id !in answered && it.header.expiresAtMillis > now }
            .mapNotNull { request ->
                open(request) { PayloadCodec.decodeCheckinRequestOrNull(it) }?.let { payload ->
                    val known = personBySigner(request.header.senderSigningKey)
                    IncomingCheckin(request.id, known ?: payload.fromName, known != null, payload.askedAtMillis)
                }
            }
        incoming.filter { notifiedCheckins.add(it.requestId) }.forEach { WellbeingNotifier.showCheckin(appContext, it.fromName) }

        val own = settings.ownSosId
        _state.update {
            it.copy(
                peers = peers.values.toList(),
                ownSosId = own,
                ownSos = own?.let(node::deliveryOf),
                ownSosReadableByRescuer = own?.let { id -> store.get(id)?.header?.recipientKeyId?.contentEquals(myKeyId) == false } ?: false,
                inbox = inbox,
                people = peopleStatus,
                incomingCheckins = incoming,
                escalation = settings.escalation,
                carried = all.count { m -> !m.own },
            )
        }
    }

    private fun sealedTo(message: StoredMessage, keyId: ByteArray): Boolean =
        PayloadSealer.recipientKeyIds(message.envelope.encryptedPayload)?.any { it.contentEquals(keyId) } == true

    /** Decrypts once per message and caches the result; HPKE is too costly to repeat on every refresh. */
    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> open(message: StoredMessage, decode: (ByteArray) -> T?): T? {
        opened[message.id]?.let { return if (it === NOT_OPENABLE) null else it as T }
        val value = PayloadSealer.openOrNull(message.envelope.encryptedPayload, identity.recipientKeys, message.id)?.let(decode)
        opened[message.id] = value ?: NOT_OPENABLE
        return value
    }

    private fun log(line: String) {
        val stamp = java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(java.util.Date())
        _state.update { it.copy(events = (listOf("$stamp  $line") + it.events).take(MAX_EVENTS)) }
    }

    private fun report(problem: RuntimeProblem, error: Throwable) {
        _state.update { it.copy(problem = problem) }
        log("${problem.name}: ${error.javaClass.simpleName}")
    }

    /** Runs [block] on the mesh thread; any exception becomes a logged problem, never a crash. */
    private fun launchSafe(block: suspend () -> Unit): Job = scope.launch { guarded { block() } }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report(RuntimeProblem.UNEXPECTED, e)
        }
    }

    // --- Nearby callbacks: they only post work to the mesh thread ----------------------

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            launchSafe {
                if (info.serviceId != SERVICE_ID) return@launchSafe
                discovered[endpointId] = info.endpointName
                // Never downgrade a live link to "found".
                if (peers[endpointId]?.connected != true) peers[endpointId] = PeerInfo(endpointId, info.endpointName, connected = false)
                // Tie-break: only the smaller name initiates, so a pair opens one connection (mesh-network R2.3).
                if (_state.value.localName < info.endpointName && endpointId !in connecting && peers[endpointId]?.connected != true) {
                    requestConnection(endpointId, info.endpointName, System.currentTimeMillis())
                }
                refresh()
            }
        }

        override fun onEndpointLost(endpointId: String) {
            launchSafe {
                discovered.remove(endpointId)
                if (peers[endpointId]?.connected == false) peers.remove(endpointId)
                refresh()
            }
        }
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            launchSafe { peers[endpointId] = PeerInfo(endpointId, info.endpointName, connected = false) }
            // Every link is accepted: authenticity comes from envelope signatures, not from the radio.
            client.acceptConnection(endpointId, payloads)
        }

        override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
            launchSafe {
                connecting -= endpointId
                val name = peers[endpointId]?.name ?: discovered[endpointId] ?: endpointId
                if (resolution.status.statusCode == ConnectionsStatusCodes.STATUS_OK) {
                    peers[endpointId] = PeerInfo(endpointId, name, connected = true)
                    val session = newSession(endpointId, name)
                    sessions[endpointId] = session
                    session.start(System.currentTimeMillis())
                    log("connected to $name")
                } else {
                    // Kept in `discovered`, so the next tick retries.
                    peers[endpointId] = PeerInfo(endpointId, name, connected = false)
                }
                refresh()
            }
        }

        override fun onDisconnected(endpointId: String) {
            launchSafe {
                sessions.remove(endpointId)
                connecting -= endpointId
                val name = peers.remove(endpointId)?.name
                if (endpointId in discovered) peers[endpointId] = PeerInfo(endpointId, name ?: endpointId, connected = false)
                name?.let { log("disconnected from $it") }
                refresh()
            }
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            launchSafe { onFrame(endpointId, bytes) }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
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
        /** Different from the radio test, so test traffic never mixes with real messages. */
        const val SERVICE_ID = "app.afterlight.rescue.mesh"
        const val SOS_COUNTDOWN_SECONDS = 5
        private val STRATEGY = Strategy.P2P_CLUSTER
        private val UPLOADED_TYPES = setOf(MessageType.SOS, MessageType.SIGHTING, MessageType.ACK)
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val TICK_MILLIS = 15_000L
        private const val RETRY_MILLIS = 30_000L
        private const val UPLOAD_BATCH = 100
        private const val UPLOAD_BACKOFF_MILLIS = 60_000L
        private const val MAX_EVENTS = 100
        private const val SHAKING_WINDOW_MILLIS = 60 * 60_000L
        private const val SAMPLE_WINDOW_MILLIS = 30 * 60_000L

        /** Steps are read from the incident on, but never further back than an SOS lives. */
        private const val MAX_STEPS_LOOKBACK_MILLIS = EnvelopeFactory.DEFAULT_SOS_TTL_MILLIS
        private val NOT_OPENABLE = Any()
    }
}
