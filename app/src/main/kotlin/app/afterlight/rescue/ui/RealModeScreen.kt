package app.afterlight.rescue.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.afterlight.mesh.DeliveryState
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.LocationSource
import app.afterlight.protocol.SosTrigger
import app.afterlight.rescue.R
import app.afterlight.rescue.data.AppSettings
import app.afterlight.rescue.data.FamilyContact
import app.afterlight.rescue.data.RescuerPairing
import app.afterlight.rescue.data.Role
import app.afterlight.rescue.identity.DeviceIdentity
import app.afterlight.rescue.mesh.InboxItem
import app.afterlight.rescue.mesh.MeshPermissions
import app.afterlight.rescue.mesh.MeshRuntime
import app.afterlight.rescue.mesh.RelayService
import app.afterlight.rescue.mesh.RuntimeProblem
import app.afterlight.rescue.notify.DirectPath
import app.afterlight.rescue.notify.LocalAlerts
import app.afterlight.rescue.data.isE164
import app.afterlight.rescue.data.truncateUtf8
import androidx.compose.runtime.mutableLongStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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
        RelayControls(runtime)
        when (current) {
            Role.CITIZEN -> CitizenPanel(runtime, settings)
            Role.RESCUER -> RescuerPanel(runtime, settings, identity)
            Role.FIXED_NODE -> FixedNodePanel(runtime, settings)
        }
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
    Card(colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Assertive }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(
                    when (problem) {
                        RuntimeProblem.SOS_FAILED -> R.string.problem_sos_failed
                        RuntimeProblem.ACK_FAILED -> R.string.problem_ack_failed
                        RuntimeProblem.KEYS_WERE_RESET -> R.string.problem_keys_reset
                        RuntimeProblem.NO_E164_CONTACTS -> R.string.problem_no_e164
                        RuntimeProblem.UNEXPECTED -> R.string.problem_unexpected
                    },
                ),
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            TextButton(onClick = runtime::dismissProblem) { Text(stringResource(R.string.problem_dismiss)) }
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
        state.lastUploadAtMillis?.let { Text(stringResource(R.string.real_uploaded_at, time.format(Date(it)))) }
    }

    Text(stringResource(R.string.real_direct_title), style = MaterialTheme.typography.titleMedium)
    Button(onClick = { directResult = LocalAlerts.dialEmergency(context) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(stringResource(R.string.real_call_emergency, stringResource(R.string.emergency_number)))
    }
    val family = settings.family
    if (family.isNotEmpty()) {
        OutlinedButton(
            onClick = { directResult = LocalAlerts.smsFamily(context, family, settings.displayName, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())) },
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
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.rescuer_pairing_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.rescuer_pairing_hint))
            SelectionContainer { Text(pairing.code(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
            Text(stringResource(R.string.pairing_fingerprint, pairing.fingerprint()), style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { share(context, pairing.code()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.rescuer_pairing_share)) }
        }
    }
    Text(stringResource(R.string.sim_inbox_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    if (state.inbox.isEmpty()) Text(stringResource(R.string.sim_inbox_empty))
    // Ages ("measured 12 min ago") must keep moving even when no new message arrives.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    state.inbox.sortedByDescending { it.receivedAtMillis }.forEach { item -> InboxCard(item, maxOf(now, item.receivedAtMillis), onAck = { runtime.acknowledge(item.sosId) }) }
}

/**
 * Rescuer view of one SOS (sos-management R10): trigger, every location clue and reading with its
 * source and age, and the disclaimer. Shared by real mode and the simulation; [now] is the clock
 * used for ages (the simulation passes its simulated time).
 */
@Composable
internal fun InboxCard(item: InboxItem, now: Long, onAck: () -> Unit) {
    val context = LocalContext.current
    val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val payload = item.payload
            val name = payload?.displayName?.ifBlank { null } ?: stringResource(R.string.inbox_unknown_person)
            Text(stringResource(R.string.inbox_title, name), style = MaterialTheme.typography.titleMedium)
            if (payload != null) {
                Text(stringResource(if (payload.trigger == SosTrigger.MANUAL) R.string.inbox_trigger_manual else R.string.inbox_trigger_automatic), fontWeight = FontWeight.Bold)
            } else {
                Text(stringResource(R.string.inbox_unreadable))
            }
            Text(stringResource(R.string.inbox_times, time.format(Date(item.createdAtMillis)), time.format(Date(item.receivedAtMillis))) + " · " + pluralStringResource(R.plurals.sim_hops, item.hops, item.hops))
            if (payload != null) {
                if (payload.currentFix == null) Text(stringResource(R.string.inbox_no_current_fix))
                payload.currentFix?.let { Text(stringResource(R.string.inbox_current_fix, fixText(it), age(now, it.measuredAtMillis))) }
                payload.lastKnownFix?.let { Text(stringResource(R.string.inbox_last_fix, fixText(it), age(now, it.measuredAtMillis), sourceLabel(context, it.source))) }
            }
            item.sightings.sortedByDescending { it.receivedAtMillis }.forEach { sighting ->
                Text(stringResource(R.string.inbox_sighting, sighting.nodeLabel, time.format(Date(sighting.receivedAtMillis))) + (sighting.fix?.let { " · " + fixText(it) } ?: ""))
            }
            payload?.evidence?.forEach { evidence ->
                Text(
                    when (evidence) {
                        is Evidence.HeartRate -> stringResource(R.string.inbox_heart_rate, evidence.bpm, age(now, evidence.measuredAtMillis), evidence.source)
                        is Evidence.Steps -> stringResource(R.string.inbox_steps, evidence.count, age(now, evidence.endMillis), evidence.source)
                        is Evidence.Shaking -> stringResource(R.string.inbox_shaking, time.format(Date(evidence.atMillis)))
                    },
                )
            }
            Text(stringResource(R.string.inbox_disclaimer), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.acknowledged) {
                    Text(stringResource(R.string.sim_inbox_acknowledged))
                } else {
                    Button(onClick = onAck, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.inbox_ack)) }
                }
                OutlinedButton(onClick = { LocalAlerts.dialEmergency(context) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.real_call_emergency, stringResource(R.string.emergency_number)))
                }
            }
        }
    }
}

@Composable
private fun FixedNodePanel(runtime: MeshRuntime, settings: AppSettings) {
    var label by remember { mutableStateOf(settings.fixedNodeLabel) }
    var position by remember { mutableStateOf(settings.fixedNodePosition) }
    Text(stringResource(R.string.fixed_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.fixed_hint))
    OutlinedTextField(value = label, onValueChange = { label = it.take(48); settings.fixedNodeLabel = label }, label = { Text(stringResource(R.string.fixed_label)) }, modifier = Modifier.fillMaxWidth())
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
        Button(
            onClick = { settings.rescuer = parsed; paired = parsed; code = ""; runtime.reloadTrust() },
            enabled = parsed != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.setup_pair)) }
    }

    if (role == Role.CITIZEN) {
        Text(stringResource(R.string.setup_family_title), style = MaterialTheme.typography.titleSmall)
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

private fun sourceLabel(context: Context, source: LocationSource): String = context.getString(
    when (source) {
        LocationSource.GNSS -> R.string.source_gnss
        LocationSource.NETWORK -> R.string.source_network
        LocationSource.FIXED_NODE -> R.string.source_fixed
    },
)

/** Age from the measurement time, never from the arrival time (clinical-safety steering). */
@Composable
private fun age(now: Long, measuredAt: Long): String {
    val minutes = ((now - measuredAt).coerceAtLeast(0) / 60_000).toInt()
    return pluralStringResource(R.plurals.age_minutes, minutes, minutes)
}
