package app.afterlight.rescue.spike

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.afterlight.rescue.R
import java.text.DateFormat
import java.util.Date

// Dark, high-contrast palette. Text on background exceeds WCAG AA (well above 4.5:1).
private val SpikeColors = darkColorScheme(
    background = Color(0xFF0B0D10),
    surface = Color(0xFF0B0D10),
    onBackground = Color(0xFFF2F2F2),
    onSurface = Color(0xFFF2F2F2),
    primary = Color(0xFFFFB347),
    onPrimary = Color(0xFF1A1000),
)

@Composable
fun SpikeScreen(node: SpikeNode) {
    val context = LocalContext.current
    val state by node.state.collectAsStateWithLifecycle()
    var missing by remember { mutableStateOf(SpikePermissions.missing(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        missing = SpikePermissions.missing(context)
    }

    MaterialTheme(colorScheme = SpikeColors) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.spike_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(stringResource(R.string.spike_disclaimer), style = MaterialTheme.typography.bodyMedium)

                // Status is always text, announced to TalkBack when it changes.
                Text(
                    text = stringResource(if (state.running) R.string.spike_state_running else R.string.spike_state_stopped),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (state.running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (state.localName.isNotEmpty()) {
                    Text(stringResource(R.string.spike_local_name, state.localName))
                }

                if (missing.isNotEmpty()) {
                    Text(stringResource(R.string.spike_missing_permissions, missing.joinToString { it.substringAfterLast('.') }))
                    Button(
                        onClick = { permissionLauncher.launch(missing.toTypedArray()) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) { Text(stringResource(R.string.spike_grant_permissions)) }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { if (state.running) SpikeNodeService.stop(context) else SpikeNodeService.start(context) },
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                            colors = ButtonDefaults.buttonColors(),
                        ) { Text(stringResource(if (state.running) R.string.spike_stop else R.string.spike_start)) }
                        OutlinedButton(
                            onClick = node::sendToAllConnected,
                            enabled = state.peers.any { it.status == PeerStatus.CONNECTED },
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                        ) { Text(stringResource(R.string.spike_send_now)) }
                    }
                }

                Text(
                    stringResource(R.string.spike_counters, state.sent, state.received, state.valid, state.rejected),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )

                Text(stringResource(R.string.spike_peers), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                if (state.peers.isEmpty()) {
                    Text(stringResource(R.string.spike_no_peers))
                } else {
                    state.peers.forEach { peer -> Text("${peer.name} · ${stringResource(peer.status.label())}") }
                }

                HorizontalDivider()
                Text(stringResource(R.string.spike_events), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                val timeFormat = remember { DateFormat.getTimeInstance(DateFormat.MEDIUM) }
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(state.events) { event ->
                        Text(
                            text = "${timeFormat.format(Date(event.atMillis))}  ${stringResource(event.kind.label)}  ${event.peer}  ${event.detail}".trim(),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun PeerStatus.label(): Int = when (this) {
    PeerStatus.FOUND -> R.string.spike_peer_found
    PeerStatus.CONNECTING -> R.string.spike_peer_connecting
    PeerStatus.CONNECTED -> R.string.spike_peer_connected
}
