package app.afterlight.rescue.simulation

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keeps the simulation across configuration changes. All calls happen on the main thread. */
class SimulationViewModel : ViewModel() {
    private val simulation = MeshSimulation()
    private val _state = MutableStateFlow(simulation.state())
    val state: StateFlow<SimulationState> = _state.asStateFlow()

    fun createSos() = update { createSos() }
    fun meetCitizenAndRelay() = update { encounter(MeshSimulation.CITIZEN, MeshSimulation.RELAY) }
    fun meetRelayAndRescuer() = update { encounter(MeshSimulation.RELAY, MeshSimulation.RESCUER) }
    fun acknowledge() = update { acknowledgeAll() }
    fun reset() = update { reset() }

    private inline fun update(action: MeshSimulation.() -> Unit) {
        simulation.action()
        _state.value = simulation.state()
    }
}
