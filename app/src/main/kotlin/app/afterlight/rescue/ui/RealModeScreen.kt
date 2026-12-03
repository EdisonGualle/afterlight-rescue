package app.afterlight.rescue.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.afterlight.lifesignal.Answer
import app.afterlight.lifesignal.RescuerTriage
import app.afterlight.lifesignal.RiskLevel
import app.afterlight.lifesignal.TriageInput
import app.afterlight.lifesignal.WellbeingSettings
import app.afterlight.mesh.DeliveryState
import app.afterlight.protocol.CheckinAnswer
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.LocationSource
import app.afterlight.protocol.SosTrigger
import app.afterlight.rescue.R
import app.afterlight.rescue.data.AppSettings
import app.afterlight.rescue.data.FamilyContact
import app.afterlight.rescue.data.Person
import app.afterlight.rescue.data.RescuerPairing
import app.afterlight.rescue.data.Role
import app.afterlight.rescue.data.isE164
import app.afterlight.rescue.data.truncateUtf8
import app.afterlight.rescue.health.HealthStatus
import app.afterlight.rescue.identity.DeviceIdentity
import app.afterlight.rescue.mesh.InboxItem
import app.afterlight.rescue.mesh.MeshPermissions
import app.afterlight.rescue.mesh.MeshRuntime
import app.afterlight.rescue.mesh.RelayService
import app.afterlight.rescue.mesh.RuntimeProblem
import app.afterlight.rescue.notify.DirectPath
import app.afterlight.rescue.notify.EmergencyNumbers
import app.afterlight.rescue.notify.LocalAlerts
import app.afterlight.rescue.notify.WellbeingNotifier
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Real mode: real radios, sensors and contacts (sos-management R9.3). */
@Composable
fun RealModeScreen(runtime: MeshRuntime, settings: AppSettings, identity: DeviceIdentity, modifier: Modifier = Modifier) {
    var role by remember { mutableStateOf(settings.role) }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.real_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.real_emergency_priority), style = MaterialTheme.typography.bodyMedium)
        val current = role
        if (current == null) {
            RolePicker { picked -> settings.role = picked; role = picked }
            return@Column
        }
        ProblemBanner(runtime)
        IncomingCheckins(runtime)
        RelayControls(runtime)
        when (current) {
            Role.CITIZEN -> {
                CitizenPanel(runtime, settings)
                WatchPanel(runtime, settings)
            }
            Role.RESCUER -> RescuerPanel(runtime, settings, identity)
            Role.FIXED_NODE -> FixedNodePanel(runtime, settings)
        }
        if (current != Role.FIXED_NODE) PeoplePanel(runtime, settings, identity, current)
        HorizontalDivider()
        SetupPanel(runtime, settings, current, onChangeRole = { settings.role = null; role = null })
        EventLog(runtime)
    }
}

@Composable
private fun RolePicker(onPick: (Role) -> Unit) {
    Text(stringResource(R.string.real_pick_role), style = MaterialTheme.typography.titleMedium)
    Button(onClick = { onPick(Role.CITIZEN) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.role_citizen)) }
    OutlinedButton(onClick = { onPick(Role.RESCUER) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.role_rescuer)) }
    OutlinedButton(onClick = { onPick(Role.FIXED_NODE) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.role_fixed_node)) }
}

@Composable
private fun ProblemBanner(runtime: MeshRuntime) {
    val state by runtime.state.collectAsStateWithLifecycle()
    val problem = state.problem ?: return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Assertive }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(
                    when (problem) {
                        RuntimeProblem.SOS_FAILED -> R.string.problem_sos_failed
                        RuntimeProblem.ACK_FAILED -> R.string.problem_ack_failed
                        RuntimeProblem.KEYS_WERE_RESET -> R.string.problem_keys_reset
                        RuntimeProblem.NO_E164_CONTACTS -> R.string.problem_no_e164
                        RuntimeProblem.CHECKIN_FAILED -> R.string.problem_checkin_failed
                        RuntimeProblem.UNEXPECTED -> R.string.problem_unexpected
                    },
                ),
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            TextButton(onClick = runtime::dismissProblem) { Text(stringResource(R.string.problem_dismiss)) }
        }
    }
}

/** "Are you OK?" from a paired person. Only the person's own answer confirms anything. */
@Composable
private fun IncomingCheckins(runtime: MeshRuntime) {
    val state by runtime.state.collectAsStateWithLifecycle()
    val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    state.incomingCheckins.forEach { checkin ->
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (checkin.known) R.string.checkin_from_known else R.string.checkin_from_unknown, checkin.fromName, time.format(Date(checkin.askedAtMillis))),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { runtime.answerCheckin(checkin.requestId, CheckinAnswer.OK) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sim_watch_ok)) }
                    OutlinedButton(onClick = { runtime.answerCheckin(checkin.requestId, CheckinAnswer.NEED_HELP) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sim_watch_help)) }
                    TextButton(onClick = { runtime.answerCheckin(checkin.requestId, CheckinAnswer.LATER) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.checkin_later)) }
                }
            }
        }
    }
}

@Composable
private fun RelayControls(runtime: MeshRuntime) {
    val context = LocalContext.current
    val state by runtime.state.collectAsStateWithLifecycle()
    var missing by remember { mutableStateOf(MeshPermissions.missing(context)) }
    var optionalMissing by remember { mutableStateOf(MeshPermissions.optionalMissing(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        missing = MeshPermissions.missing(context)
        optionalMissing = MeshPermissions.optionalMissing(context)
    }
    // Permissions granted in system Settings are picked up when the user comes back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        missing = MeshPermissions.missing(context)
        optionalMissing = MeshPermissions.optionalMissing(context)
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (state.running) R.string.real_relay_on else R.string.real_relay_off),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            val connected = state.peers.count { it.connected }
            Text(pluralStringResource(R.plurals.real_peers, connected, connected))
            Text(stringResource(R.string.real_carried, state.carried))
            if (missing.isNotEmpty()) {
                Text(stringResource(R.string.spike_missing_permissions, missing.joinToString { it.substringAfterLast('.') }))
                Button(onClick = { launcher.launch((missing + optionalMissing).distinct().toTypedArray()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.spike_grant_permissions))
                }
                OutlinedButton(onClick = { openAppSettings(context) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.real_open_settings))
                }
            } else if (optionalMissing.isNotEmpty()) {
                Text(stringResource(R.string.real_optional_permissions, optionalMissing.joinToString { it.substringAfterLast('.') }), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { launcher.launch(optionalMissing.toTypedArray()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.real_enable_optional))
                }
            }
            if (state.running) {
                OutlinedButton(onClick = { RelayService.stop(context) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.real_relay_stop)) }
            } else {
                Button(onClick = { RelayService.start(context) }, enabled = missing.isEmpty(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.real_relay_start))
                }
            }
        }
    }
}

@Composable
private fun CitizenPanel(runtime: MeshRuntime, settings: AppSettings) {
    val context = LocalContext.current
    val state by runtime.state.collectAsStateWithLifecycle()
    var directResult by remember { mutableStateOf<DirectPath?>(null) }
    val emergency = remember(settings.emergencyOverride) { LocalAlerts.emergencyNumber(context, settings) }
    // The countdown lives in MeshRuntime, so rotation, tab changes or a locked screen do not lose it.
    val countdown = state.sosCountdown

    if (countdown != null) {
        Text(
            stringResource(R.string.real_sos_countdown, countdown),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        )
        OutlinedButton(onClick = { runtime.cancelSosCountdown() }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.real_sos_cancel)) }
    } else {
        Button(
            onClick = {
                // An SOS needs the relay to travel; start it from this visible user action if it is off.
                if (!state.running && MeshPermissions.missing(context).isEmpty()) RelayService.start(context)
                runtime.startSosCountdown()
            },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
        ) {
            Text(stringResource(R.string.real_sos_button), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }
    }
    if (settings.rescuer == null) Text(stringResource(R.string.real_no_rescuer_warning), color = MaterialTheme.colorScheme.error)
    if (!state.running && MeshPermissions.missing(context).isNotEmpty()) Text(stringResource(R.string.real_relay_needed), color = MaterialTheme.colorScheme.error)

    val record = state.ownSos
    if (record != null) {
        val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
        Text(stringResource(R.string.sim_delivery_title), style = MaterialTheme.typography.titleMedium)
        listOf(DeliveryState.SAVED to R.string.delivery_saved, DeliveryState.RECEIVED_BY_NODE to R.string.delivery_received_by_node, DeliveryState.RECEIVED_BY_RESCUER to R.string.delivery_received_by_rescuer)
            .forEach { (deliveryState, label) ->
                val event = record.events.firstOrNull { it.state == deliveryState }
                Text(stringResource(label) + ": " + (event?.let { stringResource(R.string.delivery_step_done, time.format(Date(it.atMillis))) } ?: stringResource(R.string.delivery_step_pending)))
            }
        if (record.state == DeliveryState.EXPIRED) Text(stringResource(R.string.real_sos_expired))
        if (!record.reached(DeliveryState.RECEIVED_BY_RESCUER)) Text(stringResource(R.string.delivery_not_guaranteed))
        state.ownSosUploadedAtMillis?.let { Text(stringResource(R.string.real_uploaded_at, time.format(Date(it)))) }
        state.escalation?.takeIf { it.sosId == state.ownSosId?.toString() }?.let { esc ->
            Text(
                when {
                    settings.ownSosTestReadingOnly -> stringResource(R.string.esc_test_reading)
                    settings.family.isEmpty() -> stringResource(R.string.esc_no_contacts)
                    !LocalAlerts.canSendSms(context) -> stringResource(R.string.esc_no_permission)
                    esc.smsSent -> stringResource(R.string.esc_sms_sent) + if (esc.callPlaced) " " + stringResource(R.string.esc_call_placed) else ""
                    esc.lastSmsAttemptMillis > 0 -> stringResource(R.string.esc_sms_retrying)
                    else -> stringResource(R.string.esc_sms_waiting)
                },
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }

    Text(stringResource(R.string.real_direct_title), style = MaterialTheme.typography.titleMedium)
    Button(onClick = { directResult = LocalAlerts.dialEmergency(context, emergency) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(stringResource(R.string.real_call_emergency, emergency))
    }
    val family = settings.family
    if (family.isNotEmpty()) {
        OutlinedButton(
            onClick = {
                // The person is pressing this button, so the SMS is a request they sent.
                val text = LocalAlerts.smsText(context, SosTrigger.MANUAL, settings.displayName, System.currentTimeMillis(), emergency, settings.lastKnownFix)
                directResult = LocalAlerts.smsFamily(context, family, text)
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.real_text_family)) }
        OutlinedButton(onClick = { directResult = LocalAlerts.callFamily(context, family.first()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.real_call_family, family.first().name))
        }
    }
    directResult?.let {
        Text(
            stringResource(
                when (it) {
                    DirectPath.SMS_SENT -> R.string.direct_sms_handed
                    DirectPath.SMS_COMPOSER_OPENED -> R.string.direct_sms_composer
                    DirectPath.CALL_STARTED -> R.string.direct_call_started
                    DirectPath.DIALER_OPENED -> R.string.direct_dialer
                    DirectPath.FAILED -> R.string.direct_failed
                },
            ),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** Watch monitoring through Health Connect (lifesignal R4, R6). Off until the person turns it on. */
@Composable
private fun WatchPanel(runtime: MeshRuntime, settings: AppSettings) {
    val state by runtime.state.collectAsStateWithLifecycle()
    val wb = state.wellbeing
    var enabled by remember { mutableStateOf(settings.watchMonitoring) }
    val countdownSeconds = WellbeingSettings().countdownMillis / 1000
    val permissionLauncher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        runtime.setWatchMonitoring(enabled)
    }
    // An automatic SOS needs an unanswered "Are you OK?", so monitoring stays off until the
    // question can reach the person. Re-checked on resume, after the person visits Settings.
    val context = LocalContext.current
    var canAsk by remember { mutableStateOf(WellbeingNotifier.canAsk(context)) }
    var triedWithoutNotifications by remember { mutableStateOf(false) }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canAsk = WellbeingNotifier.canAsk(context)
        if (canAsk) {
            enabled = true
            runtime.setWatchMonitoring(true)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canAsk = WellbeingNotifier.canAsk(context) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(wb.questionOpen) {
        while (wb.questionOpen) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.watch_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.watch_hint), style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = enabled, onCheckedChange = { wanted ->
                    when {
                        !wanted || WellbeingNotifier.canAsk(context) -> {
                            enabled = wanted
                            runtime.setWatchMonitoring(wanted)
                        }
                        needsNotificationPermission(context) -> {
                            triedWithoutNotifications = true
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        else -> triedWithoutNotifications = true
                    }
                })
            }
            if (!canAsk && (enabled || triedWithoutNotifications)) {
                Text(
                    stringResource(R.string.watch_needs_notifications),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                OutlinedButton(onClick = { openNotificationSettings(context) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.watch_open_notification_settings))
                }
            }
            if (!enabled) return@Column
            when (wb.health) {
                HealthStatus.UNAVAILABLE -> Text(stringResource(R.string.watch_hc_unavailable))
                HealthStatus.NEEDS_UPDATE -> Text(stringResource(R.string.watch_hc_update))
                HealthStatus.AVAILABLE -> if (!wb.permitted) {
                    Button(
                        onClick = { permissionLauncher.launch(runtime.health.readPermissions + runtime.health.backgroundPermission + debugWritePermission(runtime)) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.watch_grant)) }
                }
            }
            if (!state.running) Text(stringResource(R.string.watch_needs_relay), color = MaterialTheme.colorScheme.error)
            val latest = wb.latest
            Text(
                if (latest == null) stringResource(R.string.watch_no_data)
                else stringResource(R.string.watch_latest, latest.bpm, minutesAgo(latest.measuredAtMillis), latest.source),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (wb.questionOpen) {
                val asked = wb.questionAskedAtMillis ?: now
                val left = (countdownSeconds - (now - asked) / 1000).coerceAtLeast(0)
                Text(stringResource(R.string.sim_watch_question), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.sim_watch_countdown, left), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { runtime.answerWellbeing(Answer.OK) }, modifier = Modifier.heightIn(min = 56.dp)) { Text(stringResource(R.string.sim_watch_ok)) }
                    OutlinedButton(onClick = { runtime.answerWellbeing(Answer.NEED_HELP) }, modifier = Modifier.heightIn(min = 56.dp)) { Text(stringResource(R.string.sim_watch_help)) }
                }
            }
            if (runtime.health.canWriteTestData() && wb.permitted) {
                TextButton(onClick = runtime::writeTestReading) { Text(stringResource(R.string.watch_debug_reading)) }
            }
        }
    }
}

private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    runCatching { context.startActivity(intent) }
}

private fun debugWritePermission(runtime: MeshRuntime): Set<String> =
    if (runtime.health.canWriteTestData()) setOf(app.afterlight.rescue.health.HealthReader.WRITE_HEART_RATE) else emptySet()

@Composable
private fun RescuerPanel(runtime: MeshRuntime, settings: AppSettings, identity: DeviceIdentity) {
    val context = LocalContext.current
    val state by runtime.state.collectAsStateWithLifecycle()
    val pairing = remember { RescuerPairing(identity.signer.publicKey, identity.recipientKeys.publicKey) }
    LaunchedEffect(Unit) {
        // A rescuer trusts its own ACK key, so its own confirmations stop forwarding on this node too.
        if (settings.rescuer?.code() != pairing.code()) {
            settings.rescuer = pairing
            runtime.reloadTrust()
        }
    }
    MyCodeCard(stringResource(R.string.rescuer_pairing_title), stringResource(R.string.rescuer_pairing_hint), pairing, context)
    Inbox(runtime, settings, showAck = true, title = stringResource(R.string.sim_inbox_title), items = state.inbox.filter { it.fromPerson == null })
}

/** Ranked inbox, newest problems first, with the rule-based evidence summary. */
@Composable
private fun Inbox(runtime: MeshRuntime, settings: AppSettings, showAck: Boolean, title: String, items: List<InboxItem>) {
    val context = LocalContext.current
    val emergency = remember(settings.emergencyOverride) { LocalAlerts.emergencyNumber(context, settings) }
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    if (items.isEmpty()) Text(stringResource(R.string.sim_inbox_empty))
    // Ages ("12 min ago") must keep moving even when no new message arrives.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    val byId = items.associateBy { it.sosId.toString() }
    RescuerTriage.rank(items.map { it.toTriage() }, now).forEach { result ->
        val item = byId.getValue(result.id)
        InboxCard(item, now, emergency, showAck, onAck = { runtime.acknowledge(item.sosId) })
    }
}

internal fun InboxItem.toTriage() = TriageInput(sosId.toString(), createdAtMillis, acknowledged, payload, sightings)

/**
 * One SOS (sos-management R10): level, why, and every clue with its source and age, from the shared
 * [RescuerTriage]. Shared by real mode and the simulation; [now] is the clock used for ages.
 */
@Composable
internal fun InboxCard(item: InboxItem, now: Long, emergency: String, showAck: Boolean, onAck: () -> Unit) {
    val context = LocalContext.current
    val triage = remember(item, now) { RescuerTriage.assess(item.toTriage(), now) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val name = item.fromPerson ?: item.payload?.displayName?.ifBlank { null } ?: stringResource(R.string.inbox_unknown_person)
            Text(stringResource(R.string.inbox_title, name), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(
                    when (triage.level) {
                        RiskLevel.HIGH -> R.string.triage_high
                        RiskLevel.MEDIUM -> R.string.triage_medium
                        RiskLevel.LOW -> R.string.triage_low
                    },
                ),
                fontWeight = FontWeight.Bold,
                color = if (triage.level == RiskLevel.HIGH) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            triage.reasons.forEach { Text("• $it") }
            HorizontalDivider()
            // The last summary line is the core disclaimer; the localized one with the right number replaces it.
            triage.summary.dropLast(1).forEach { Text(it) }
            Text(pluralStringResource(R.plurals.sim_hops, item.hops, item.hops), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.inbox_disclaimer, emergency), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.acknowledged) {
                    Text(stringResource(R.string.sim_inbox_acknowledged))
                } else if (showAck) {
                    Button(onClick = onAck, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.inbox_ack)) }
                }
                OutlinedButton(onClick = { LocalAlerts.dialEmergency(context, emergency) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.real_call_emergency, emergency))
                }
            }
        }
    }
}

/** Family: pair by code or QR, receive their SOS, ask "Are you OK?" (sos-management R7, lifesignal R1). */
@Composable
private fun PeoplePanel(runtime: MeshRuntime, settings: AppSettings, identity: DeviceIdentity, role: Role) {
    val context = LocalContext.current
    val state by runtime.state.collectAsStateWithLifecycle()
    val mine = remember { RescuerPairing(identity.signer.publicKey, identity.recipientKeys.publicKey) }
    var people by remember { mutableStateOf(settings.people) }
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }

    Text(stringResource(R.string.people_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    Text(stringResource(R.string.people_hint), style = MaterialTheme.typography.bodySmall)
    if (role != Role.RESCUER) MyCodeCard(stringResource(R.string.people_my_code), stringResource(R.string.people_my_code_hint), mine, context)

    state.people.forEach { status ->
        val person = people.firstOrNull { it.pairing.fingerprint() == status.fingerprint } ?: return@forEach
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${status.name} · ${status.fingerprint}", style = MaterialTheme.typography.titleSmall)
                val answer = status.answer
                Text(
                    when {
                        status.askedAtMillis == null -> stringResource(R.string.people_never_asked)
                        answer == null -> stringResource(R.string.people_unconfirmed, time.format(Date(status.askedAtMillis)))
                        else -> stringResource(
                            when (answer.answer) {
                                CheckinAnswer.OK -> R.string.people_answer_ok
                                CheckinAnswer.NEED_HELP -> R.string.people_answer_help
                                CheckinAnswer.LATER -> R.string.people_answer_later
                            },
                            time.format(Date(answer.answeredAtMillis)),
                        )
                    },
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                answer?.evidence?.filterIsInstance<Evidence.HeartRate>()?.firstOrNull()?.let {
                    Text(stringResource(R.string.watch_latest, it.bpm, minutesAgo(it.measuredAtMillis), it.source), style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { runtime.askPerson(person) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.people_ask)) }
                    TextButton(onClick = {
                        people = people - person
                        settings.people = people
                        runtime.reloadTrust()
                    }) { Text(stringResource(R.string.setup_remove)) }
                }
            }
        }
    }
    val familyInbox = state.inbox.filter { it.fromPerson != null }
    if (familyInbox.isNotEmpty()) Inbox(runtime, settings, showAck = false, title = stringResource(R.string.people_sos_title), items = familyInbox)

    if (people.size < AppSettings.MAX_PEOPLE) {
        OutlinedTextField(value = name, onValueChange = { name = truncateUtf8(it, 32) }, label = { Text(stringResource(R.string.setup_manual_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = code, onValueChange = { code = it.trim() }, label = { Text(stringResource(R.string.people_code)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        val parsed = RescuerPairing.parseOrNull(code)
        val isMe = parsed?.code() == mine.code()
        if (code.isNotBlank()) {
            Text(
                when {
                    parsed == null -> stringResource(R.string.setup_pairing_invalid)
                    isMe -> stringResource(R.string.people_is_me)
                    else -> stringResource(R.string.setup_pairing_check, parsed.fingerprint())
                },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { QrCodes.scan(context) { value -> if (value != null) code = value.trim() } }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.pairing_scan))
            }
            Button(
                onClick = {
                    people = people + Person(name.ifBlank { parsed!!.fingerprint() }, parsed!!)
                    settings.people = people
                    code = ""
                    name = ""
                    runtime.reloadTrust()
                },
                enabled = parsed != null && !isMe,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.people_add)) }
        }
    }
}

/** Shows a pairing code as text, fingerprint and QR, with a share button. */
@Composable
private fun MyCodeCard(title: String, hint: String, pairing: RescuerPairing, context: Context) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.Start) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(hint)
            QrImage(pairing.code(), stringResource(R.string.pairing_qr_description))
            SelectionContainer { Text(pairing.code(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
            Text(stringResource(R.string.pairing_fingerprint, pairing.fingerprint()), style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { share(context, pairing.code()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.rescuer_pairing_share)) }
        }
    }
}

@Composable
private fun FixedNodePanel(runtime: MeshRuntime, settings: AppSettings) {
    var label by remember { mutableStateOf(settings.fixedNodeLabel) }
    var position by remember { mutableStateOf(settings.fixedNodePosition) }
    Text(stringResource(R.string.fixed_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.fixed_hint))
    OutlinedTextField(value = label, onValueChange = { settings.fixedNodeLabel = it; label = settings.fixedNodeLabel }, label = { Text(stringResource(R.string.fixed_label)) }, modifier = Modifier.fillMaxWidth())
    Text(position?.let { stringResource(R.string.fixed_position, fixText(it)) } ?: stringResource(R.string.fixed_no_position))
    OutlinedButton(
        onClick = {
            runtime.location.lastKnownFix()?.let { fix ->
                val fixed = fix.copy(source = LocationSource.FIXED_NODE)
                settings.fixedNodePosition = fixed
                position = fixed
            }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(stringResource(R.string.fixed_use_location)) }
}

@Composable
private fun SetupPanel(runtime: MeshRuntime, settings: AppSettings, role: Role, onChangeRole: () -> Unit) {
    val context = LocalContext.current
    val state by runtime.state.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf(settings.displayName) }
    var code by remember { mutableStateOf("") }
    var paired by remember { mutableStateOf(settings.rescuer) }
    var family by remember { mutableStateOf(settings.family) }
    var server by remember { mutableStateOf(settings.serverUrl) }
    var consent by remember { mutableStateOf(settings.sightingsConsent) }
    var emergency by remember { mutableStateOf(settings.emergencyOverride) }
    var confirmErase by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(PickPhone()) { uri ->
        val contact = uri?.let { readPhone(context, it) } ?: return@rememberLauncherForActivityResult
        family = (family + contact).distinctBy { it.phone }.take(AppSettings.MAX_FAMILY)
        settings.family = family
    }

    Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    OutlinedTextField(
        value = name,
        onValueChange = { settings.displayName = it; name = settings.displayName },
        label = { Text(stringResource(R.string.setup_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    if (role != Role.RESCUER) {
        Text(paired?.let { stringResource(R.string.setup_paired, it.fingerprint()) } ?: stringResource(R.string.setup_not_paired))
        OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text(stringResource(R.string.setup_pairing_code)) }, modifier = Modifier.fillMaxWidth())
        val parsed = RescuerPairing.parseOrNull(code)
        if (code.isNotBlank()) Text(parsed?.let { stringResource(R.string.setup_pairing_check, it.fingerprint()) } ?: stringResource(R.string.setup_pairing_invalid))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { QrCodes.scan(context) { value -> if (value != null) code = value.trim() } }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.pairing_scan))
            }
            Button(
                onClick = { settings.rescuer = parsed; paired = parsed; code = ""; runtime.reloadTrust() },
                enabled = parsed != null,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.setup_pair)) }
        }
    }

    if (role == Role.CITIZEN) {
        Text(stringResource(R.string.setup_family_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.setup_family_hint), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.setup_family_sms_position), style = MaterialTheme.typography.bodySmall)
        family.forEach { contact ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${contact.name} · ${contact.phone}")
                    if (!isE164(contact.phone)) Text(stringResource(R.string.setup_not_e164), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = { family = family - contact; settings.family = family }) { Text(stringResource(R.string.setup_remove)) }
            }
        }
        if (family.size < AppSettings.MAX_FAMILY) {
            OutlinedButton(onClick = { runCatching { picker.launch(Unit) } }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.setup_add_family)) }
            // Manual entry: works without a contacts app and lets the user type the +country format.
            var manualName by remember { mutableStateOf("") }
            var manualPhone by remember { mutableStateOf("") }
            OutlinedTextField(value = manualName, onValueChange = { manualName = truncateUtf8(it, 64) }, label = { Text(stringResource(R.string.setup_manual_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = manualPhone, onValueChange = { manualPhone = it.filter { c -> c.isDigit() || c == '+' }.take(16) }, label = { Text(stringResource(R.string.setup_manual_phone)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedButton(
                onClick = {
                    family = (family + FamilyContact(manualName.ifBlank { manualPhone }, manualPhone)).distinctBy { it.phone }.take(AppSettings.MAX_FAMILY)
                    settings.family = family
                    manualName = ""
                    manualPhone = ""
                },
                enabled = manualPhone.length >= 7,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.setup_manual_add)) }
        }
    }

    OutlinedTextField(
        value = emergency,
        onValueChange = { value -> emergency = value.filter { it.isDigit() }.take(6); settings.emergencyOverride = emergency },
        label = { Text(stringResource(R.string.setup_emergency, LocalAlerts.emergencyNumber(context, settings))) },
        isError = emergency.isNotEmpty() && !EmergencyNumbers.isValidOverride(emergency),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    if (role != Role.FIXED_NODE) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = consent, onCheckedChange = { consent = it; settings.sightingsConsent = it })
            Text(stringResource(R.string.setup_sightings_consent))
        }
    }

    OutlinedTextField(value = server, onValueChange = { server = it; settings.serverUrl = it }, label = { Text(stringResource(R.string.setup_server)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Text(stringResource(R.string.setup_server_hint), style = MaterialTheme.typography.bodySmall)
    if (role == Role.CITIZEN) {
        OutlinedButton(onClick = { runtime.registerWithServer() }, enabled = server.isNotBlank() && family.isNotEmpty(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.setup_register))
        }
        state.registrationStatus?.let { Text(stringResource(R.string.setup_register_status, it)) }
    }

    TextButton(onClick = onChangeRole) { Text(stringResource(R.string.setup_change_role)) }
    if (confirmErase) {
        Text(stringResource(R.string.setup_erase_confirm), color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { runtime.eraseAll(); confirmErase = false; onChangeRole() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(R.string.setup_erase_yes))
            }
            OutlinedButton(onClick = { confirmErase = false }) { Text(stringResource(R.string.real_sos_cancel)) }
        }
    } else {
        TextButton(onClick = { confirmErase = true }) { Text(stringResource(R.string.setup_erase)) }
    }
}

@Composable
private fun EventLog(runtime: MeshRuntime) {
    val state by runtime.state.collectAsStateWithLifecycle()
    if (state.events.isEmpty()) return
    Text(stringResource(R.string.spike_events), style = MaterialTheme.typography.titleSmall)
    state.events.take(20).forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
}

/** Opens the system contact picker for a phone number. Only the picked entry is readable; no READ_CONTACTS. */
private class PickPhone : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit) = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data
}

private fun readPhone(context: Context, uri: Uri): FamilyContact? = runCatching {
    context.contentResolver.query(
        uri,
        arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
        null,
        null,
        null,
    )?.use { c ->
        if (!c.moveToFirst()) return@use null
        val name = c.getString(0).orEmpty().take(64)
        val phone = c.getString(1).orEmpty().filter { it.isDigit() || it == '+' }
        if (phone.isBlank()) null else FamilyContact(name.ifBlank { phone }, phone)
    }
}.getOrNull()

/** For permissions denied with "don't ask again": only the system Settings screen can grant them. */
private fun openAppSettings(context: Context) {
    val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun share(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun fixText(fix: LocationFix): String =
    String.format(Locale.US, "%.5f, %.5f ±%d m", fix.latitude, fix.longitude, fix.accuracyMeters)

private fun minutesAgo(at: Long): Int = ((System.currentTimeMillis() - at).coerceAtLeast(0) / 60_000).toInt()
