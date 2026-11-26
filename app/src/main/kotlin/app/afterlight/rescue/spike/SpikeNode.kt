package app.afterlight.rescue.spike

import android.content.Context
import androidx.annotation.StringRes
import app.afterlight.protocol.Envelope
import app.afterlight.protocol.EnvelopeCodec
import app.afterlight.protocol.EnvelopeHeader
import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.HeaderCodec
import app.afterlight.protocol.MessageType
import app.afterlight.protocol.Priority
import app.afterlight.protocol.SignatureVerifier
import app.afterlight.protocol.SignedBytes
import app.afterlight.protocol.ValidationResult
import app.afterlight.rescue.R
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
import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Ed25519Verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.UUID

enum class SpikeEventKind(@param:StringRes val label: Int) {
    STARTED(R.string.spike_event_started),
    STOPPED(R.string.spike_event_stopped),
    START_FAILED(R.string.spike_event_start_failed),
    FOUND(R.string.spike_event_found),
    LOST(R.string.spike_event_lost),
    CONNECTED(R.string.spike_event_connected),
    CONNECT_FAILED(R.string.spike_event_connect_failed),
    DISCONNECTED(R.string.spike_event_disconnected),
    SENT(R.string.spike_event_sent),
    RECEIVED_VALID(R.string.spike_event_received_valid),
    RECEIVED_REJECTED(R.string.spike_event_received_rejected),
}

/** [detail] holds only identifiers or rejection reasons, never message contents. */
data class SpikeEvent(val atMillis: Long, val kind: SpikeEventKind, val peer: String, val detail: String)

enum class PeerStatus { FOUND, CONNECTING, CONNECTED }

data class SpikePeer(val endpointId: String, val name: String, val status: PeerStatus)

data class SpikeState(
    val running: Boolean = false,
    val localName: String = "",
    val peers: List<SpikePeer> = emptyList(),
    val sent: Int = 0,
    val received: Int = 0,
    val valid: Int = 0,
    val rejected: Int = 0,
    val events: List<SpikeEvent> = emptyList(),
)

/**
 * Transport spike: proves that two phones exchange signed envelopes over Nearby Connections
 * without Internet, and records what happens while the screen is locked.
 *
 * Every connection request is accepted; authenticity comes from envelope signatures, not from
 * the radio link. Events are appended to `files/spike-events.csv` for the battery test matrix.
 */
class SpikeNode(context: Context) {
    private val appContext = context.applicationContext
    private val client = Nearby.getConnectionsClient(appContext)
    private val random = SecureRandom()
    private val eventFile = File(appContext.filesDir, EVENT_FILE)

    // Spike only: a fresh identity per process. The real app keeps keys in Android Keystore.
    private val keyPair = Ed25519Sign.KeyPair.newKeyPair()
    private val signer = Ed25519Sign(keyPair.privateKey)
    private val validator = EnvelopeValidator(TinkVerifier)

    private val _state = MutableStateFlow(SpikeState())
    val state: StateFlow<SpikeState> = _state.asStateFlow()

    fun start() {
        if (_state.value.running) return
        val name = newPseudonym()
        _state.update { SpikeState(running = true, localName = name) }

        client.startAdvertising(
            name,
            SERVICE_ID,
            lifecycleCallback,
            AdvertisingOptions.Builder().setStrategy(STRATEGY).build(),
        ).addOnFailureListener { record(SpikeEventKind.START_FAILED, "", "advertise ${it.javaClass.simpleName}") }

        client.startDiscovery(
            SERVICE_ID,
            discoveryCallback,
            DiscoveryOptions.Builder().setStrategy(STRATEGY).build(),
        ).addOnFailureListener { record(SpikeEventKind.START_FAILED, "", "discover ${it.javaClass.simpleName}") }

        record(SpikeEventKind.STARTED, name, "")
    }

    fun stop() {
        if (!_state.value.running) return
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        record(SpikeEventKind.STOPPED, "", "")
        _state.update { it.copy(running = false, peers = emptyList()) }
    }

    /** Sends one new signed test envelope to every connected peer. */
    fun sendToAllConnected() {
        val connected = _state.value.peers.filter { it.status == PeerStatus.CONNECTED }
        if (connected.isEmpty()) return
        val (id, bytes) = newTestEnvelope()
        client.sendPayload(connected.map { it.endpointId }, Payload.fromBytes(bytes))
            .addOnSuccessListener {
                _state.update { it.copy(sent = it.sent + connected.size) }
                connected.forEach { peer -> record(SpikeEventKind.SENT, peer.name, id.toString()) }
            }
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (info.serviceId != SERVICE_ID) return
            upsertPeer(SpikePeer(endpointId, info.endpointName, PeerStatus.FOUND))
            record(SpikeEventKind.FOUND, info.endpointName, "")
            // Tie-break: only the side with the smaller name initiates, so the pair opens one connection.
            if (_state.value.localName < info.endpointName) requestConnection(endpointId, info.endpointName)
        }

        override fun onEndpointLost(endpointId: String) {
            val peer = peer(endpointId) ?: return
            if (peer.status == PeerStatus.FOUND) removePeer(endpointId)
            record(SpikeEventKind.LOST, peer.name, "")
        }
    }

    private val lifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            upsertPeer(SpikePeer(endpointId, info.endpointName, PeerStatus.CONNECTING))
            client.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
            val name = peer(endpointId)?.name.orEmpty()
            if (resolution.status.statusCode == ConnectionsStatusCodes.STATUS_OK) {
                upsertPeer(SpikePeer(endpointId, name, PeerStatus.CONNECTED))
                record(SpikeEventKind.CONNECTED, name, "")
            } else {
                removePeer(endpointId)
                record(SpikeEventKind.CONNECT_FAILED, name, "status ${resolution.status.statusCode}")
            }
        }

        override fun onDisconnected(endpointId: String) {
            val name = peer(endpointId)?.name.orEmpty()
            removePeer(endpointId)
            record(SpikeEventKind.DISCONNECTED, name, "")
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val name = peer(endpointId)?.name.orEmpty()
            val envelope = payload.asBytes()?.let(EnvelopeCodec::decodeOrNull)
            _state.update { it.copy(received = it.received + 1) }
            if (envelope == null) {
                reject(name, "MALFORMED_FRAME")
                return
            }
            when (val result = validator.validate(envelope, System.currentTimeMillis())) {
                is ValidationResult.Valid -> {
                    _state.update { it.copy(valid = it.valid + 1) }
                    record(SpikeEventKind.RECEIVED_VALID, name, "${result.header.id} hops=${envelope.hopCount}")
                }
                is ValidationResult.Invalid -> reject(name, result.reason.name)
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    private fun requestConnection(endpointId: String, name: String) {
        upsertPeer(SpikePeer(endpointId, name, PeerStatus.CONNECTING))
        client.requestConnection(_state.value.localName, endpointId, lifecycleCallback)
            .addOnFailureListener { error ->
                val code = (error as? com.google.android.gms.common.api.ApiException)?.statusCode
                if (code != ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT) {
                    upsertPeer(SpikePeer(endpointId, name, PeerStatus.FOUND))
                    record(SpikeEventKind.CONNECT_FAILED, name, "request ${code ?: error.javaClass.simpleName}")
                }
            }
    }

    private fun newTestEnvelope(): Pair<UUID, ByteArray> {
        val now = System.currentTimeMillis()
        val header = EnvelopeHeader(
            version = HeaderCodec.CURRENT_VERSION,
            id = UUID.randomUUID(),
            type = MessageType.SOS,
            originPseudonym = _state.value.localName.toByteArray(Charsets.US_ASCII),
            recipientKeyId = TEST_RECIPIENT,
            createdAtMillis = now,
            expiresAtMillis = now + TEST_TTL_MILLIS,
            priority = Priority.NORMAL,
            maxHops = 10,
            refersTo = null,
            senderSigningKey = keyPair.publicKey,
        )
        val headerBytes = HeaderCodec.encode(header)
        // Opaque test bytes standing in for an encrypted payload; no personal data in the spike.
        val opaque = ByteArray(TEST_BODY_SIZE).also(random::nextBytes)
        val signature = signer.sign(SignedBytes.of(headerBytes, opaque))
        return header.id to EnvelopeCodec.encode(Envelope(headerBytes, opaque, signature, hopCount = 0))
    }

    private fun reject(peer: String, reason: String) {
        _state.update { it.copy(rejected = it.rejected + 1) }
        record(SpikeEventKind.RECEIVED_REJECTED, peer, reason)
    }

    private fun peer(endpointId: String) = _state.value.peers.firstOrNull { it.endpointId == endpointId }

    private fun upsertPeer(peer: SpikePeer) = _state.update { state ->
        state.copy(peers = state.peers.filterNot { it.endpointId == peer.endpointId } + peer)
    }

    private fun removePeer(endpointId: String) = _state.update { state ->
        state.copy(peers = state.peers.filterNot { it.endpointId == endpointId })
    }

    private fun record(kind: SpikeEventKind, peer: String, detail: String) {
        val event = SpikeEvent(System.currentTimeMillis(), kind, peer, detail)
        _state.update { it.copy(events = (listOf(event) + it.events).take(MAX_EVENTS_IN_MEMORY)) }
        runCatching { eventFile.appendText("${event.atMillis},${kind.name},${peer},${detail}\n") }
    }

    private fun newPseudonym(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return "AL-" + (1..6).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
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
        /** Official guide: use the package name as the service id. */
        const val SERVICE_ID = "app.afterlight.rescue"
        private val STRATEGY = Strategy.P2P_CLUSTER
        private val TEST_RECIPIENT = "TEST".toByteArray(Charsets.US_ASCII)
        private const val TEST_TTL_MILLIS = 60L * 60 * 1000
        private const val TEST_BODY_SIZE = 256
        private const val MAX_EVENTS_IN_MEMORY = 200
        const val EVENT_FILE = "spike-events.csv"
    }
}
