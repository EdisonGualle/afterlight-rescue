package app.afterlight.rescue.mesh

import android.content.Context
import app.afterlight.crypto.PayloadSealer
import app.afterlight.mesh.DeliveryRecord
import app.afterlight.mesh.DeliveryState
import app.afterlight.mesh.EnvelopeFactory
import app.afterlight.mesh.MeshNode
import app.afterlight.mesh.MeshSession
import app.afterlight.mesh.StoredMessage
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
import app.afterlight.rescue.data.Role
import app.afterlight.rescue.data.SqliteMessageStore
import app.afterlight.rescue.data.isE164
import app.afterlight.rescue.data.truncateUtf8
import app.afterlight.rescue.gateway.ConnectivityWatcher
import app.afterlight.rescue.gateway.ServerClient
import app.afterlight.rescue.identity.DeviceIdentity
import app.afterlight.rescue.sensors.LocationClues
import app.afterlight.rescue.sensors.ShakeMonitor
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
import java.util.UUID
import java.util.concurrent.Executors

data class PeerInfo(val endpointId: String, val name: String, val connected: Boolean)

/** One SOS in the rescuer inbox, decrypted on this device. [payload] is null if it could not be opened. */
data class InboxItem(
    val sosId: UUID,
    val createdAtMillis: Long,
    val receivedAtMillis: Long,
    val hops: Int,
    val acknowledged: Boolean,
    val payload: SosPayload?,
    val sightings: List<SightingPayload>,
)

/** Problems shown to the user instead of crashing (codes, never contents). */
enum class RuntimeProblem { SOS_FAILED, ACK_FAILED, KEYS_WERE_RESET, NO_E164_CONTACTS, UNEXPECTED }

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
    val lastUploadAtMillis: Long? = null,
    val registrationStatus: String? = null,
    val problem: RuntimeProblem? = null,
    /** Identifiers and counts only, never message contents (security-privacy R5.2). */
    val events: List<String> = emptyList(),
)

/**
 * Real mode: the mesh engine over Nearby Connections, persisted in SQLite, with this device's keys.
 *
 * Threading: everything that touches [MeshNode] or the store runs on one "mesh" thread, because the
 * engine is not thread-safe; radio callbacks only post work to it. HTTP runs on a separate "io"
 * thread so a slow server never stalls the radio. No exception escapes: failures are logged and
 * shown as a [RuntimeProblem].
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

    val location = LocationClues(appContext, settings)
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
    private var ticker: Job? = null
    private var countdownJob: Job? = null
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
        store.eraseAll()
        settings.erase()
        identity.erase()
        opened.clear()
        node = buildNode()
        rebindSessions()
        _state.update { MeshUiState(running = it.running, localName = it.localName, peers = it.peers) }
        refresh()
    }

    // --- SOS -----------------------------------------------------------------------------

    private fun createSos(trigger: SosTrigger, extraEvidence: List<Evidence>) {
        try {
            val now = System.currentTimeMillis()
            settings.ownSosId?.let { id ->
                val record = node.deliveryOf(id)
                if (record != null && record.state != DeliveryState.EXPIRED && !record.reached(DeliveryState.RECEIVED_BY_RESCUER) && store.get(id) != null) {
                    log("SOS already active")
                    return
                }
            }
            val evidence = buildList {
                addAll(extraEvidence)
                shake.lastShaking?.takeIf { now - it.first <= SHAKING_WINDOW_MILLIS }?.let { add(Evidence.Shaking(it.first, it.second)) }
            }.take(SosPayload.MAX_EVIDENCE)
            val name = truncateUtf8(settings.displayName, SosPayload.MAX_NAME_BYTES)
            val payload = SosPayload(trigger, name, location.currentFix(now), location.lastKnownFix(), evidence)
            val rescuer = settings.rescuer
            // Without a paired rescuer the SOS still travels and still triggers server notifications,
            // but only this device can open its details. The UI says so.
            val recipientKey = rescuer?.recipientKey ?: identity.recipientKeys.publicKey
            val recipientKeyId = rescuer?.recipientKeyId ?: identity.recipientKeys.keyId
            val id = UUID.randomUUID()
            val sealed = PayloadSealer.seal(PayloadCodec.encode(payload), listOf(recipientKey), id)
            node.originate(factory.sos(recipientKeyId, sealed, now, id = id), now)
            settings.rememberOwnSos(id)
            log("SOS saved ($trigger)")
            pushInventory(now)
            uploadPending(force = true)
            refresh()
        } catch (e: Exception) {
            report(RuntimeProblem.SOS_FAILED, e)
        }
    }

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

    private fun tick() {
        val now = System.currentTimeMillis()
        node.purgeExpired(now)
        location.start()
        retryConnections(now)
        pushInventory(now)
        uploadPending(force = false)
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
     * Gateway role (mesh-network R10): any phone with Internet uploads what it carries. The HTTP call
     * runs on the io thread; after a failure it waits [UPLOAD_BACKOFF_MILLIS] unless Internet just appeared.
     */
    private fun uploadPending(force: Boolean) {
        val now = System.currentTimeMillis()
        if (uploading || settings.serverUrl.isBlank() || !connectivity.hasInternet()) return
        if (!force && now < nextUploadAt) return
        val pending = store.all()
            .filter { (it.header.type == MessageType.SOS || it.header.type == MessageType.SIGHTING) && it.header.expiresAtMillis > now && !store.isUploaded(it.id) }
            .take(UPLOAD_BATCH)
        if (pending.isEmpty()) return
        uploading = true
        val envelopes: List<Envelope> = pending.map { it.envelope }
        scope.launch {
            val result = withContext(ioDispatcher) { runCatching { server.upload(envelopes) } }
            uploading = false
            result.onSuccess { answered ->
                answered.forEach { i -> pending.getOrNull(i)?.let { store.markUploaded(it.id, it.header.expiresAtMillis) } }
                nextUploadAt = 0
                _state.update { it.copy(lastUploadAtMillis = System.currentTimeMillis()) }
                log("server answered for ${answered.size} of ${pending.size}")
            }.onFailure {
                nextUploadAt = System.currentTimeMillis() + UPLOAD_BACKOFF_MILLIS
                log("upload failed: ${it.javaClass.simpleName}")
            }
        }
    }

    private fun refresh() {
        val myKeyId = identity.recipientKeys.keyId
        val all = store.all()
        val sightingsBySos = all.filter { it.header.type == MessageType.SIGHTING }.groupBy { it.header.refersTo }
        val inbox = node.sosForMe().filterNot { it.own }.map { sos ->
            InboxItem(
                sos.id,
                sos.header.createdAtMillis,
                sos.receivedAtMillis,
                sos.envelope.hopCount,
                node.isAcknowledged(sos.id),
                open(sos) { PayloadCodec.decodeSosOrNull(it) },
                sightingsBySos[sos.id].orEmpty().mapNotNull { sighting -> open(sighting) { PayloadCodec.decodeSightingOrNull(it) } },
            )
        }
        val own = settings.ownSosId
        _state.update {
            it.copy(
                peers = peers.values.toList(),
                ownSosId = own,
                ownSos = own?.let(node::deliveryOf),
                ownSosReadableByRescuer = own?.let { id -> store.get(id)?.header?.recipientKeyId?.contentEquals(myKeyId) == false } ?: false,
                inbox = inbox,
                carried = all.count { m -> !m.own },
            )
        }
    }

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
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val TICK_MILLIS = 15_000L
        private const val RETRY_MILLIS = 30_000L
        private const val UPLOAD_BATCH = 100
        private const val UPLOAD_BACKOFF_MILLIS = 60_000L
        private const val MAX_EVENTS = 100
        private const val SHAKING_WINDOW_MILLIS = 60 * 60_000L
        private val NOT_OPENABLE = Any()
    }
}
