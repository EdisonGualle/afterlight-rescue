package app.afterlight.rescue

import android.app.Application
import app.afterlight.rescue.data.AppSettings
import app.afterlight.rescue.data.SqliteMessageStore
import app.afterlight.rescue.identity.DeviceIdentity
import app.afterlight.rescue.mesh.MeshRuntime
import app.afterlight.rescue.spike.SpikeNode

/** Manual dependency container: one instance per process, created on first use. */
class AfterlightApp : Application() {
    val spikeNode: SpikeNode by lazy { SpikeNode(this) }
    val settings: AppSettings by lazy { AppSettings(this) }
    val identity: DeviceIdentity by lazy { DeviceIdentity(this) }
    val meshRuntime: MeshRuntime by lazy { MeshRuntime(this, settings, identity, SqliteMessageStore(this)) }

    override fun onCreate() {
        super.onCreate()
        // Key generation (Keystore AES, Ed25519, X25519) can take hundreds of ms on slow phones:
        // do it off the main thread at launch instead of during the first frame of the Real tab.
        Thread({ runCatching { identity.signer.publicKey; identity.recipientKeys } }, "afterlight-keys").start()
    }
}
