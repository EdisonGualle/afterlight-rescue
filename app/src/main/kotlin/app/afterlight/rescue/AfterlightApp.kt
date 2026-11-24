package app.afterlight.rescue

import android.app.Application
import app.afterlight.rescue.spike.SpikeNode

/** Manual dependency container: one instance per process, created on first use. */
class AfterlightApp : Application() {
    val spikeNode: SpikeNode by lazy { SpikeNode(this) }
}
