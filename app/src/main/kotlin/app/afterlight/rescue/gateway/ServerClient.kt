package app.afterlight.rescue.gateway

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Base64
import app.afterlight.mesh.MessageSigner
import app.afterlight.protocol.Envelope
import app.afterlight.protocol.RegistrationContact
import app.afterlight.protocol.RegistrationMessage
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * The ids the server answered for. [answered] holds indexes into [sent], as [ServerClient.upload]
 * returns them. An index outside [sent] is ignored.
 */
fun answeredIds(sent: List<UUID>, answered: Set<Int>): Set<UUID> = answered.mapNotNull { sent.getOrNull(it) }.toSet()

/** Minimal HTTP client for the optional sync server. Called from a background thread only. */
class ServerClient(private val baseUrl: () -> String) {

    /**
     * Uploads envelopes. Returns the indexes the server answered for (ACCEPTED, DUPLICATE or REJECTED):
     * all three are final, so the caller stops retrying them. A rejected envelope retried forever
     * would block the ones behind it.
     */
    fun upload(envelopes: List<Envelope>): Set<Int> {
        if (envelopes.isEmpty()) return emptySet()
        val body = JSONObject().put(
            "envelopes",
            JSONArray().apply {
                envelopes.forEach {
                    put(
                        JSONObject()
                            .put("headerBytes", b64(it.headerBytes))
                            .put("encryptedPayload", b64(it.encryptedPayload))
                            .put("signature", b64(it.signature))
                            .put("hopCount", it.hopCount),
                    )
                }
            },
        )
        val results = JSONObject(post("/api/v1/sync/messages", body)).getJSONArray("results")
        return (0 until results.length()).map { results.getJSONObject(it) }
            .filter { it.getString("status") in setOf("ACCEPTED", "DUPLICATE", "REJECTED") }
            .map { it.getInt("index") }
            .toSet()
    }

    /** Registers this phone's signing key and contacts (security-privacy R8). Returns the server status. */
    fun register(signer: MessageSigner, displayName: String, contacts: List<RegistrationContact>): String {
        val challenge = Base64.decode(JSONObject(post("/api/v1/users/challenge", JSONObject())).getString("challenge"), Base64.NO_WRAP)
        val signature = signer.sign(RegistrationMessage.bytes(challenge, signer.publicKey, displayName, contacts))
        val body = JSONObject()
            .put("signingKey", b64(signer.publicKey))
            .put("challenge", b64(challenge))
            .put("signature", b64(signature))
            .put("displayName", displayName)
            .put("contacts", JSONArray().apply { contacts.forEach { put(JSONObject().put("name", it.name).put("phone", it.phone)) } })
        return JSONObject(post("/api/v1/users", body)).getString("status")
    }

    private fun post(path: String, body: JSONObject): String {
        val base = baseUrl()
        if (base.isBlank()) throw IOException("server not configured")
        val connection = URL(base + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = TIMEOUT_MILLIS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val stream = if (connection.responseCode in 200..499) connection.errorStream ?: connection.inputStream else throw IOException("HTTP ${connection.responseCode}")
            return stream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private companion object {
        const val TIMEOUT_MILLIS = 15_000
    }
}

/**
 * Calls [onInternet] whenever the phone gets a validated Internet connection (mesh-network R10).
 * Any phone running the app becomes a gateway for the SOS messages it carries.
 */
class ConnectivityWatcher(context: Context, private val onInternet: () -> Unit) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private var registered = false

    @Volatile private var validated = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        // Fires on every signal-strength change too: act only when Internet appears.
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val now = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val appeared = now && !validated
            validated = now
            if (appeared) onInternet()
        }

        override fun onLost(network: Network) {
            validated = false
        }
    }

    fun start() {
        if (registered || manager == null) return
        runCatching { manager.registerDefaultNetworkCallback(callback) }.onSuccess { registered = true }
    }

    fun stop() {
        if (!registered) return
        runCatching { manager?.unregisterNetworkCallback(callback) }
        registered = false
    }

    fun hasInternet(): Boolean = manager?.getNetworkCapabilities(manager.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}
