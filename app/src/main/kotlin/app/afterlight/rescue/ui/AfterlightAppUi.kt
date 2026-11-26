package app.afterlight.rescue.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.afterlight.rescue.AfterlightApp
import app.afterlight.rescue.R
import app.afterlight.rescue.simulation.SimulationScreen
import app.afterlight.rescue.spike.SpikeScreen
import app.afterlight.rescue.ui.theme.AfterlightTheme

private enum class Tab(val label: Int, val glyph: String) {
    SIMULATION(R.string.tab_simulation, "◎"),
    REAL(R.string.tab_real, "SOS"),
    TRANSPORT_TEST(R.string.tab_transport_test, "⇄"),
}

/** Top-level destinations: Simulation for judges, Real for real phones (sos-management R9). Glyphs are decorative. */
@Composable
fun AfterlightAppUi(app: AfterlightApp) {
    AfterlightTheme {
        var tab by rememberSaveable { mutableStateOfTab() }
        Scaffold(
            bottomBar = {
                NavigationBar {
                    Tab.entries.forEach { entry ->
                        NavigationBarItem(
                            selected = tab == entry,
                            onClick = { tab = entry },
                            icon = { Text(entry.glyph, modifier = Modifier.clearAndSetSemantics { }) },
                            label = { Text(stringResource(entry.label)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            },
        ) { padding ->
            val content = Modifier.fillMaxSize().padding(padding)
            when (tab) {
                Tab.SIMULATION -> SimulationScreen(content)
                Tab.REAL -> RealModeScreen(app.meshRuntime, app.settings, app.identity, content)
                Tab.TRANSPORT_TEST -> SpikeScreen(app.spikeNode, content)
            }
        }
    }
}

private fun mutableStateOfTab() = androidx.compose.runtime.mutableStateOf(Tab.SIMULATION)
