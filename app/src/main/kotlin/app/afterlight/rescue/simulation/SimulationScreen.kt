package app.afterlight.rescue.simulation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.afterlight.mesh.DeliveryRecord
import app.afterlight.mesh.DeliveryState
import app.afterlight.rescue.R
import app.afterlight.rescue.ui.theme.AfterlightTheme
import java.text.DateFormat
import java.util.Date

@Composable
fun SimulationScreen(modifier: Modifier = Modifier, viewModel: SimulationViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val timeFormat = remember { DateFormat.getTimeInstance(DateFormat.MEDIUM) }
    val hasSos = state.citizenSos != null
    val rescuerHasPending = state.rescuerInbox.any { !it.acknowledged }

    Column(modifier = modifier) {
        // The network stays pinned so every action visibly moves a pulse between phones.
        NetworkStrip(state, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp))

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SimulationBanner()

            Text(stringResource(R.string.sim_steps_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.sim_steps_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                if (state.nextStep == SimStep.DONE) {
                    stringResource(R.string.sim_step_done)
                } else {
                    stringResource(R.string.sim_next, stringResource(state.nextStep.label()))
                },
                style = MaterialTheme.typography.titleSmall,
                color = AfterlightTheme.colors.accent,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            StepButton(stringResource(R.string.sim_action_send_sos), enabled = !hasSos, highlighted = state.nextStep == SimStep.SEND_SOS, onClick = viewModel::createSos)
            StepButton(stringResource(R.string.sim_action_meet_ab), enabled = true, highlighted = state.nextStep == SimStep.MEET_AB, onClick = viewModel::meetCitizenAndRelay)
            StepButton(stringResource(R.string.sim_action_meet_bc), enabled = true, highlighted = state.nextStep == SimStep.MEET_BC, onClick = viewModel::meetRelayAndRescuer)
            StepButton(stringResource(R.string.sim_action_acknowledge), enabled = rescuerHasPending, highlighted = state.nextStep == SimStep.ACKNOWLEDGE, onClick = viewModel::acknowledge)

            DeliveryCard(state.citizenSos, timeFormat)
            RescuerInboxCard(state.rescuerInbox, timeFormat)
            EventLogCard(state.events, timeFormat)

            TextButton(onClick = viewModel::reset, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.sim_action_reset))
            }
        }
    }
}

private fun SimStep.label(): Int = when (this) {
    SimStep.SEND_SOS -> R.string.sim_action_send_sos
    SimStep.MEET_AB -> R.string.sim_action_meet_ab
    SimStep.MEET_BC -> R.string.sim_action_meet_bc
    SimStep.ACKNOWLEDGE -> R.string.sim_action_acknowledge
    SimStep.DONE -> R.string.sim_step_done
}

@Composable
private fun SimulationBanner() {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, AfterlightTheme.colors.accent),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.sim_badge),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = AfterlightTheme.colors.accent,
            )
            Text(stringResource(R.string.sim_banner), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * Three phones and the two radio links between them. When an encounter happens, a pulse
 * travels along the link that was used. The drawing is decorative; the same information is in text.
 */
@Composable
private fun NetworkStrip(state: SimulationState, modifier: Modifier = Modifier) {
    val pulse = remember { Animatable(0f) }
    val last = state.lastEvent
    LaunchedEffect(last?.sequence) {
        if (last?.kind == SimEventKind.ENCOUNTER) {
            pulse.snapTo(0f)
            pulse.animateTo(1f, tween(durationMillis = 900, easing = FastOutSlowInEasing))
        } else {
            pulse.snapTo(0f)
        }
    }
    val colors = AfterlightTheme.colors
    val outline = MaterialTheme.colorScheme.outline

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(
            modifier = Modifier.fillMaxWidth().height(56.dp).clearAndSetSemantics { },
        ) {
            val y = size.height / 2
            val xs = listOf(size.width / 6, size.width / 2, size.width * 5 / 6)
            drawLine(outline, Offset(xs[0], y), Offset(xs[1], y), strokeWidth = 4f)
            drawLine(outline, Offset(xs[1], y), Offset(xs[2], y), strokeWidth = 4f)
            val nodeColors = listOf(colors.sos, colors.accent, colors.confirmed)
            xs.forEachIndexed { index, x ->
                drawCircle(nodeColors[index], radius = 18f, center = Offset(x, y))
                drawCircle(Color.White.copy(alpha = 0.25f), radius = 28f, center = Offset(x, y), style = Stroke(width = 3f))
            }
            if (last?.kind == SimEventKind.ENCOUNTER && pulse.value in 0f..0.999f) {
                val from = xs[last.from]
                val to = xs[last.to]
                // Out and back: the pulse shows a two-way sync session.
                val t = if (pulse.value < 0.5f) pulse.value * 2 else (1 - pulse.value) * 2
                val x = from + (to - from) * t
                drawCircle(colors.accent, radius = 10f, center = Offset(x, y))
                drawCircle(colors.accent.copy(alpha = 0.3f), radius = 22f, center = Offset(x, y))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.nodes.forEach { node -> NodeCard(node, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun NodeCard(node: SimNode, modifier: Modifier) {
    val role = stringResource(
        when (node.role) {
            SimRole.CITIZEN -> R.string.sim_role_citizen
            SimRole.RELAY -> R.string.sim_role_relay
            SimRole.RESCUER -> R.string.sim_role_rescuer
        },
    )
    val held = stringResource(R.string.sim_node_holds, node.heldMessages)
    Card(
        modifier = modifier.semantics(mergeDescendants = true) { },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.sim_node_label, node.label), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(role, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Text(held, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun StepButton(label: String, enabled: Boolean, onClick: () -> Unit, highlighted: Boolean = false) {
    val modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
    if (highlighted && enabled) {
        Button(onClick = onClick, enabled = enabled, modifier = modifier) { Text(label) }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(label) }
    }
}

@Composable
private fun DeliveryCard(record: DeliveryRecord?, timeFormat: DateFormat) {
    InfoCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.sim_delivery_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (record == null) {
                Text(stringResource(R.string.sim_delivery_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                DeliveryStep(record, DeliveryState.SAVED, R.string.delivery_saved, timeFormat)
                DeliveryStep(record, DeliveryState.RECEIVED_BY_NODE, R.string.delivery_received_by_node, timeFormat)
                DeliveryStep(record, DeliveryState.RECEIVED_BY_RESCUER, R.string.delivery_received_by_rescuer, timeFormat)
            }
            if (!record.reached(DeliveryState.RECEIVED_BY_RESCUER)) {
                Text(stringResource(R.string.delivery_not_guaranteed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DeliveryStep(record: DeliveryRecord, state: DeliveryState, labelRes: Int, timeFormat: DateFormat) {
    val event = record.events.firstOrNull { it.state == state }
    val label = stringResource(labelRes)
    val detail = when {
        event == null -> stringResource(R.string.delivery_step_pending)
        event.via != null -> stringResource(R.string.delivery_step_done_via, timeFormat.format(Date(event.atMillis)), event.via!!)
        else -> stringResource(R.string.delivery_step_done, timeFormat.format(Date(event.atMillis)))
    }
    val colors = AfterlightTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "$label. $detail" },
    ) {
        // Symbol + text + colour: the state never depends on colour alone.
        // Fixed-width slot keeps both symbols aligned so the labels form one column.
        Box(Modifier.width(32.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
            Text(
                text = if (event != null) "✓" else "○",
                color = if (event != null) colors.confirmed else colors.pending,
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Column(Modifier.clearAndSetSemantics { }) {
            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = if (event != null) FontWeight.SemiBold else FontWeight.Normal)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RescuerInboxCard(items: List<SimInboxItem>, timeFormat: DateFormat) {
    InfoCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.sim_inbox_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (items.isEmpty()) {
                Text(stringResource(R.string.sim_inbox_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items.forEach { item ->
                val status = stringResource(if (item.acknowledged) R.string.sim_inbox_acknowledged else R.string.sim_inbox_not_acknowledged)
                val hops = pluralStringResource(R.plurals.sim_hops, item.hops, item.hops)
                Text(
                    stringResource(R.string.sim_inbox_item, item.from, timeFormat.format(Date(item.receivedAtMillis)), hops, status),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

@Composable
private fun EventLogCard(events: List<SimEvent>, timeFormat: DateFormat) {
    InfoCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.sim_log_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            events.take(8).forEach { event ->
                Text(
                    "${timeFormat.format(Date(event.atMillis))}  ${eventText(event)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun eventText(event: SimEvent): String {
    val labels = listOf("A", "B", "C")
    return when (event.kind) {
        SimEventKind.RESET -> stringResource(R.string.sim_log_reset)
        SimEventKind.SOS_CREATED -> stringResource(R.string.sim_log_sos_created)
        SimEventKind.ACK_CREATED -> stringResource(R.string.sim_log_ack_created)
        SimEventKind.ENCOUNTER -> stringResource(
            R.string.sim_log_encounter,
            labels[event.from],
            labels[event.to],
            event.sentByFirst,
            event.sentBySecond,
        )
    }
}

/** Full-width content card in the app palette. */
@Composable
private fun InfoCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
    ) { content() }
}
