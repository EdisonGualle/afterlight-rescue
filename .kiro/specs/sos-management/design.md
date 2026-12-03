> **Written after the code (retro-spec), 2026-12-02.** `requirements.md` was written first, on 2026-11-23. The code was then built in chat-driven sessions and team commits, not by executing this task list. This document was reconstructed from the code and tests to record the as-built design, map it to the requirements and list the remaining work as open tasks.

# Design: sos-management

## Overview

This spec covers the SOS lifecycle. A citizen creates an SOS and follows its delivery states. A rescuer reads and acknowledges it. The phone and an optional server have paths meant to warn family contacts. It also covers the one-phone simulation of this flow.

- One Android app, package `app.afterlight.rescue`, with three tabs: Simulation (opens first), Real and Radio test.
- Mesh, protocol, encryption and triage logic run in pure-JVM modules. The app adds Nearby Connections, SQLite, Android Keystore, SMS and calls.
- The Spring Boot backend is optional. It stores uploaded envelopes and prepares one notification per SOS. The default provider only writes a log line, so nobody is contacted.
- Checked so far: JVM tests, instrumented tests on an Android emulator, and the Docker stack. Nothing has been tested between physical phones. Radio transfer, screen-off operation, battery use, SMS and calls are not verified.

## Architecture (as built)

App paths are relative to `app/src/main/kotlin/app/afterlight/rescue/`. Core paths are relative to `core/<module>/src/main/kotlin/app/afterlight/<module>/`.

- `ui/AfterlightAppUi.kt`: the tabs. `ui/RealModeScreen.kt`: Real mode panels. `simulation/*`: the Simulation tab.
- `mesh/MeshRuntime.kt`: Nearby Connections adapter and state holder (`StateFlow<MeshUiState>`). `mesh/RelayService.kt`: foreground service that calls `MeshRuntime.start()` and `stop()`.
- `data/SqliteMessageStore.kt`: plain SQLite `MessageStore`. `data/AppSettings.kt`: SharedPreferences. `identity/DeviceIdentity.kt`: Ed25519 and X25519 keys wrapped by an Android Keystore AES-GCM key.
- `notify/*`: escalation planner, family SMS text, SMS, call and dialer intents, SMS result receiver. `gateway/ServerClient.kt`: upload, registration and `ConnectivityWatcher`.
- `core/mesh`: `MeshNode.kt`, `MeshSession.kt`, `EnvelopeFactory.kt`, `MeshModel.kt`, `MessageStore.kt`. `core/protocol`: `Payload.kt`, `EnvelopeValidator.kt`. `core/crypto`: `PayloadSealer.kt`. `core/lifesignal`: `RescuerTriage.kt`.
- `backend/src/main/kotlin/app/afterlight/backend/`: `sync/*`, `users/*`, `messaging/*`, `notify/NotificationService.kt`.

Wiring is manual in `AfterlightApp.kt`. There is no Room, no Hilt, no `MeshTransport` interface and no fake transport. The KDoc of `SqliteMessageStore` and `README.md` say plain SQLite was chosen to keep the build free of annotation processing; the KDoc of `MessageStore` still mentions Room. `MeshRuntime` runs all engine and store work on one `afterlight-mesh` thread and HTTP on an `afterlight-io` thread. While the relay runs, a 15 s tick (`TICK_MILLIS`) purges expired messages, retries connections, pushes the inventory, uploads, and runs the escalation and wellbeing steps.

```mermaid
flowchart LR
  UI["RealModeScreen"] --> RT["MeshRuntime"]
  UI --> LA["LocalAlerts: SMS, call, dialer"]
  RT --> LA
  RT --> MN["MeshNode"]
  MN --> DB[("SqliteMessageStore")]
  RT ---|MeshSession frames| NB["Nearby Connections"]
  RT --> SC["ServerClient"]
  SC --> BE["SyncService and outbox"]
  BE --> NS["NotificationService"]
```

## Components and interfaces

- **SOS creation.** The SOS button in `CitizenPanel` starts `RelayService` if the radio permissions are granted, then calls `MeshRuntime.startSosCountdown()` (5 s, `SOS_COUNTDOWN_SECONDS`). `cancelSosCountdown()` stops it. At zero, `createSos(SosTrigger.MANUAL, ...)` builds a `SosPayload` with `LocationClues.currentFix(now)` (the last fix if at most 2 min old), `lastKnownFix()` and shaking evidence from the last hour. It seals the payload with `PayloadSealer.seal` to the paired rescuer (or to this device when none is paired) plus paired people, at most 4 keys. It signs it with `EnvelopeFactory.sos` (TTL 24 h, 10 hops, `Priority.HIGH`), stores it with `MeshNode.originate`, then pushes the inventory, tries an upload and runs `escalationTick`. The wellbeing path calls `createSos` directly with its own trigger and evidence; the public `sendSos` has no caller.
- **Delivery states.** `MeshNode.originate` records `SAVED`. `onReceipts` adds `RECEIVED_BY_NODE`. An ACK signed by a key in `trustedRescuerKeys` adds `RECEIVED_BY_RESCUER` inside `receive`. `purgeExpired` adds `EXPIRED`. `CitizenPanel` reads `MeshUiState.ownSos`.
- **Radio session.** `MeshSession` exchanges `Inventory`, `Request`, `Envelopes` and `Receipts` frames (`SessionCodec`) through `ConnectionsClient.sendPayload`. `MeshSync.encounter` runs the same steps in memory.
- **Rescuer inbox.** `MeshRuntime.refresh()` lists SOS messages that are not own and are addressed to this device's key or sealed to it (`PayloadSealer.recipientKeyIds`). It opens each one once with `PayloadSealer.openOrNull`. `RescuerPanel` shows items without a paired-person sender; `PeoplePanel` shows the others. `Inbox` orders them with `RescuerTriage.rank`. `InboxCard`, shared with the Simulation, shows the level, reasons, evidence lines, hop count, the closing line `inbox_disclaimer` and the buttons "Confirm receipt" and "Call <number>".
- **ACK.** `MeshRuntime.acknowledge(sosId)` calls `EnvelopeFactory.ack(sos.header, now)` (refers to the SOS, addressed to its origin pseudonym, empty payload) and `MeshNode.originate`. There is no separate outbox table: own messages in the store are offered to peers through `MeshNode.inventory`.
- **Triage text.** `RescuerTriage.assess` returns `TriageResult(level, reasons, summary)` with English sentences. The `inbox_*` evidence strings in `strings.xml` (for example `inbox_times`) are not referenced by code.
- **Direct paths.** `EscalationPlanner.next(EscalationState, EscalationContext)` returns `NONE`, `SEND_SMS` or `PLACE_CALL`. `LocalAlerts.sendSmsInBackground` sends the `FamilySms.compose` text and `SmsSentReceiver` passes the radio result to `MeshRuntime.onSmsResult`. `LocalAlerts.placeCallInBackground` calls the first family contact with `TelecomManager.placeCall`. `LocalAlerts.dialEmergency` opens `ACTION_DIAL` with `LocalAlerts.emergencyNumber`: the user override, else `EmergencyNumbers.forCountry` for the network or SIM country, else 112.
- **Contacts and registration.** `SetupPanel` adds family contacts with the `PickPhone` contract (`ACTION_PICK` on `Phone.CONTENT_URI`) or by hand, at most 3 (`AppSettings.MAX_FAMILY`). "Register my contacts with the server" calls `MeshRuntime.registerWithServer()`, which sends only E.164 numbers through `ServerClient.register` (challenge, then a signed `RegistrationMessage`).
- **Gateway.** `MeshRuntime.uploadPending` posts unexpired, not yet uploaded SOS, SIGHTING and ACK envelopes, up to 100, to `POST /api/v1/sync/messages`. `ConnectivityWatcher` triggers it when a validated network appears.
- **Server.** `SyncService.ingest` validates with `EnvelopeValidator` from `:core:protocol` and writes an outbox event for new envelopes. For a registered signing key, `NotificationService.onNewEnvelope` claims one `sos_notifications` row per SOS id, applies a daily limit (5 per user by default) and calls the `NotificationDispatcher`. The default is `LoggingNotificationDispatcher` (`reachesPeople = false`).
- **Simulation.** `MeshSimulation` holds three `MeshNode` instances (A citizen, B fixed relay, C rescuer) with in-memory stores, real Ed25519 signatures, real HPKE and the real `LifeSignalEngine`. `SimulationViewModel` exposes `createSos`, `meetCitizenAndRelay`, `meetRelayAndRescuer`, `acknowledge`, the watch actions and `reset`.
- **Erase.** `SetupPanel` asks for confirmation. `MeshRuntime.eraseAll()` then calls `SqliteMessageStore.eraseAll()`, `AppSettings.erase()` and `DeviceIdentity.erase()`, and rebuilds the engine.

## Data models

- `SosPayload(trigger, displayName, currentFix, lastKnownFix, evidence, note)`, encrypted before it leaves the device. `LocationFix(latitudeE7, longitudeE7, accuracyMeters, source, measuredAtMillis)` with `LocationSource` `GNSS`, `NETWORK` or `FIXED_NODE`. `Evidence.HeartRate`, `Evidence.Steps`, `Evidence.Shaking`. `SosTrigger` `MANUAL` or `AUTOMATIC_NO_RESPONSE`.
- `EnvelopeHeader` fields used here: `id`, `type`, `originPseudonym`, `recipientKeyId`, `createdAtMillis`, `expiresAtMillis`, `priority`, `maxHops`, `refersTo`, `senderSigningKey`. `Envelope.hopCount` is outside the signature.
- `DeliveryState` (`SAVED`, `RECEIVED_BY_NODE`, `RECEIVED_BY_RESCUER`, `EXPIRED`), `DeliveryEvent(state, atMillis, via)`, `DeliveryRecord(messageId, events)`. `StoredMessage(header, envelope, receivedAtMillis, receivedFrom, own)`.
- `InboxItem(sosId, createdAtMillis, receivedAtMillis, hops, acknowledged, payload, sightings, fromPerson)`. `MeshUiState` fields used here: `sosCountdown`, `ownSosId`, `ownSos`, `inbox`, `escalation`, `lastUploadAtMillis`, `problem`, `events`, `peers`, `carried`.
- `EscalationState(sosId, smsSent, lastSmsAttemptMillis, callPlaced)`, saved with `commit()`.
- SQLite `mesh.db`: tables `messages` (wire-format envelope, `received_at`, `received_from`, `own`), `seen`, `cured`, `delivery_events` and `uploaded`. SharedPreferences `settings`: role, name, rescuer code, family, people, server URL, own SOS id, trigger and time, escalation. SharedPreferences `identity`: the keys, with the private parts wrapped.
- Backend: `sos_notifications(sos_id, user_id, status, created_at)`, inserted with `ON CONFLICT (sos_id) DO NOTHING`.

## Error handling

- `launchSafe` and `guarded` catch exceptions in `MeshRuntime`. The user sees a `RuntimeProblem` (`SOS_FAILED`, `ACK_FAILED`, `KEYS_WERE_RESET`, `NO_E164_CONTACTS`, `CHECKIN_FAILED`, `UNEXPECTED`) in `ProblemBanner`. The event log gets the exception class name only.
- With an active SOS, `createSos` logs "SOS already active" and creates nothing. The citizen panel shows no message.
- Expiry is applied by `MeshNode.purgeExpired`, which runs only on the relay tick. While the relay is off, an expired own SOS is not marked `EXPIRED`, and `ownSosActive()` still treats it as active.
- The result of `sendPayload` is not checked. A lost frame only means that no hop receipt arrives, so the state stays `SAVED`.
- Upload is skipped without a server URL or a validated network. After a failure it waits 60 s (`UPLOAD_BACKOFF_MILLIS`) unless Internet reappears. `ACCEPTED`, `DUPLICATE` and `REJECTED` are all final. `lastUploadAtMillis` is set after any successful call, whichever messages it carried.
- `smsSent` is one flag per SOS. The first `RESULT_OK` for any contact sets it, so a failed SMS to another contact is not retried. SMS retries (every 60 s, `SMS_RETRY_MILLIS`) and the call run from `escalationTick`, so they stop while the relay is off.
- Family numbers are not checked against emergency numbers. For the automatic call the code relies on Android (KDoc of `EscalationPlanner`: "Android forbids it"), and nothing in the app stops the automatic SMS to such a number. Not verified on a device.
- Rows that no longer decode are skipped (`SqliteMessageStore.row`). Keys that cannot be unwrapped are recreated and flagged `KEYS_WERE_RESET`.
- `RelayService` drops the location foreground-service type if Android refuses it, and stops if radio permissions were revoked. It returns `START_NOT_STICKY` and there is no boot receiver, so after a reboot the relay stays off until the user starts it.
- Server: a dispatcher exception marks the notification `FAILED`. A failed registration is shown as `FAILED (<exception class>)`.

## Testing strategy

| Test class | Folder | What it proves |
|---|---|---|
| `MeshNodeTest` | `core/mesh/src/test` | In memory, A reaches C through B: `SAVED`, then `RECEIVED_BY_NODE` via B, then `RECEIVED_BY_RESCUER`; hop count 2 at C; only a trusted ACK stops forwarding; an expired own SOS becomes `EXPIRED`; a tampered envelope is rejected. |
| `MeshSessionTest` | `core/mesh/src/test` | The same A to B to C path, ACK included, over the binary frames the radio uses. |
| `SightingAndLimitsTest` | `core/mesh/src/test` | A last known fix and a fixed-node sighting reach the rescuer; a relay cannot open the SOS. |
| `PayloadCodecTest`, `EnvelopeValidatorTest` | `core/protocol/src/test` | `SosPayload` and fixes round-trip; any altered bit is rejected. |
| `PayloadSealerTest` | `core/crypto/src/test` | Listed recipients open the payload; a relay cannot. |
| `RescuerTriageTest` | `core/lifesignal/src/test` | Ranking order; the disclaimer is the last summary line; no health, life or death words (property). |
| `MeshSimulationTest` | `app/src/test` | The Simulation walkthrough, manual and watch paths, with real signatures and encryption. |
| `RealModeLogicTest` | `app/src/test` | `EscalationPlanner` (SMS first, retry after 60 s, one call only for an automatic SOS), `EmergencyNumbers`, `WellbeingController`. |
| `FamilySmsTest` | `app/src/test` | SMS text from the shipped template, with and without a position, identical in five locales. |
| `AppFlowTest` | `app/src/androidTest` | On an emulator: countdown, then "Saved on this phone"; cancel saves nothing; the relay service starts and stops; the Simulation shows the rescuer card and its closing line; a debug test reading leads to the question and "I need help" saves an SOS. |
| `DataLayerTest` | `app/src/androidTest` | Keystore-wrapped keys persist; erase gives new keys; the engine over SQLite keeps states across a new store instance and still deduplicates. |
| `RegistrationAndNotificationTest`, `NotificationDispatcherTest`, `SyncServiceTest` | `backend/src/test` | Registration needs the key's signature; one alert per SOS; daily limit; the log dispatcher reaches nobody; a duplicate upload stores nothing new. |
| `UsersIntegrationTest`, `KafkaIntegrationTest` | `backend/src/test`, tag `integration` | One SOS uploaded through three gateways gives one alert, with PostgreSQL and Kafka in Testcontainers. |

Recorded runs, not repeated for this document: `docs/PENDIENTES_QA.md` (2026-12-02, branch `fix/pre-demo-hardening`) records `gradlew test` 141/141 and `connectedDebugAndroidTest` 15/15 on a Pixel 7 emulator with API 34. `scripts/qa/README.md` records an emulator run of `scripts/qa/app-e2e.ps1` against the Docker stack: registration `REGISTERED`, SOS saved and uploaded, and a dashboard row with notification `SENT`, which is a log line only.

Not verified:

- Any transfer between physical phones, the relay with the screen off, Doze or battery use. `docs/battery-test-matrix.md` has no results.
- SMS and calls from a phone. `AppFlowTest` does not grant `SEND_SMS` or `CALL_PHONE`, and no SIM was used.
- Server notifications reaching a person. The server also does not verify who signed an ACK; the dashboard shows "ACK received, signer not verified".
- The Real-mode rescuer inbox, the "Confirm receipt" button and the upload code in `MeshRuntime`. No automated test drives them; engine and simulation tests cover the shared logic, and the upload ran in the scripted `app-e2e.ps1` run above.
- Haptics (none exist), a real reboot, a run with location denied, a GNSS fix outdoors.

## Requirement coverage

`Done, tested` means an automated JVM, emulator or backend test asserts the main behaviour. It does not mean the behaviour was seen between physical phones. `Done, code only` means no automated test asserts it. `Needs real phones` means the logic exists but the criterion depends on a SIM, a radio link or a second phone and was not checked there. Test folders are listed under Testing strategy.

| ID | Status | Evidence |
|---|---|---|
| R1.1 | Partial | `mesh/MeshRuntime.kt` `startSosCountdown` (5 s), `cancelSosCountdown`; `AppFlowTest.pressingSosCountsDownThenSavesTheRequest`, `AppFlowTest.cancellingTheCountdownCreatesNoSos`. No haptic feedback. |
| R1.2 | Done, tested | `MeshRuntime.createSos` puts `currentFix` and `lastKnownFix` (accuracy, source, `measuredAtMillis`) in `SosPayload`; `AppFlowTest.pressingSosCountsDownThenSavesTheRequest`; `PayloadCodecTest` "property: any SOS payload round-trips exactly". GNSS capture in `sensors/Sensors.kt` `LocationClues` has no test. |
| R1.3 | Done, tested | Null fixes; `RescuerTriage` line "No current position when the SOS was created"; `AppFlowTest.simulationShowsTheMetroScenarioToTheRescuer`; `FamilySmsTest` "without a fix the SMS says so instead of inventing a position". |
| R1.4 | Partial | `MeshRuntime.createSos` returns early when `ownSosActive()`; nothing is replaced. Code only, no automated test. |
| R1.5 | Done, code only | `real_emergency_priority` at the top of `ui/RealModeScreen.kt`. |
| R2.1 | Done, tested | `CitizenPanel` timeline; `MeshNodeTest` "decisive demo: A reaches rescuer C through B without ever meeting C, and the ACK comes back"; `DataLayerTest.meshOverRealSqliteSurvivesRestartAndStillDeduplicates`; `AppFlowTest.pressingSosCountsDownThenSavesTheRequest` (`SAVED` line). Not seen over real radios. |
| R2.2 | Done, code only | `delivery_not_guaranteed` in `CitizenPanel` and in `simulation/SimulationScreen.kt` `DeliveryCard`. |
| R2.3 | Done, tested | `MeshNode.purgeExpired`; `MeshNodeTest` "property: an expired message is never forwarded and is purged" asserts `EXPIRED`. The `real_sos_expired` line is code only. Expiry is applied only while the relay runs. |
| R3.1 | Done, tested | `MeshNode.receive` with `EnvelopeValidator`; `MeshRuntime.refresh` and `open`; `MeshNodeTest` "a tampered envelope is rejected and not stored"; `MeshSimulationTest` "manual path: Ana's SOS reaches the rescuer through the platform node, with every location clue". The Real-mode listing has no test. |
| R3.2 | Partial | `InboxCard` and `RescuerTriage.summary`: level, created age, fixes with accuracy and age, hop count; `RescuerTriageTest` "metro case: manual SOS without GPS, last fix and a platform sighting, newest clue first"; `AppFlowTest.simulationShowsTheMetroScenarioToTheRescuer`. Received time not shown. |
| R3.3 | Done, tested | `MeshRuntime.acknowledge`, `EnvelopeFactory.ack`, `MeshNode.originate`; `MeshNodeTest` "decisive demo ..."; `MeshSessionTest` "over framed sessions, A reaches rescuer C through B and the ACK comes back". The Real-mode button has no test. |
| R3.4 | Done, code only | `StoredMessage.receivedAtMillis` set in `MeshNode.receive`; column `received_at` in `data/SqliteMessageStore.kt`. |
| R4.1 | Done, tested | `SqliteMessageStore`, `AppSettings.rememberOwnSos`; `DataLayerTest.meshOverRealSqliteSurvivesRestartAndStillDeduplicates`, `DataLayerTest.keysPersistAcrossInstancesAndSignVerifiably`. A real reboot was not tested. |
| R4.2 | Partial | `SetupPanel` "Erase all data and keys", `MeshRuntime.eraseAll`; `DataLayerTest.eraseGivesNewKeysImmediatelyWithoutRestart` covers keys only. The radio-test log `files/spike-events.csv` (`spike/SpikeNode.kt`) is not deleted. |
| R5.1 | Not done | `RelayControls` and `CitizenPanel` call `RelayService.start` with no explanation or consent step. |
| R5.2 | Partial | `mesh/RelayService.kt` `MeshPermissions`: location is optional from Android 13 and required by `spike/SpikePermissions.kt` `required()` up to Android 12L. No test runs without location. |
| R6.1 | Partial | `RelayControls` (counts), `EventLog`; `spike/SpikeScreen.kt`; `AppFlowTest.relayStartsAsForegroundServiceWithoutCrashing` reads "node started as AL-" from the event log. No neighbour names or outbox list. |
| R6.2 | Done, code only | The Simulation tab with `SimulationBanner` (`sim_badge`, `sim_banner`). `AppFlowTest` drives it but does not assert the label. |
| R6.3 | Done, tested | `simulation/MeshSimulation.kt` (three `MeshNode`, `MeshSync.encounter`); `MeshSimulationTest`; `AppFlowTest.simulationShowsTheMetroScenarioToTheRescuer`. |
| R6.4 | Done, code only | `SimulationBanner` in `simulation/SimulationScreen.kt`; tab label `tab_simulation` in `ui/AfterlightAppUi.kt`. No test asserts either. |
| R7.1 | Partial | `AppSettings.rescuer` is separate from `AppSettings.family`; there is no Remove button for the rescuer. Server side: `RegistrationAndNotificationTest` "a registered user's SOS notifies the rescue center and the family once". App part is code only. |
| R7.2 | Done, code only | `PickPhone` and `readPhone` in `ui/RealModeScreen.kt`; no `READ_CONTACTS` in `app/src/main/AndroidManifest.xml`. |
| R7.3 | Done, code only | The "Register my contacts with the server" button calls `MeshRuntime.registerWithServer`. Server side tested by `RegistrationAndNotificationTest` and `UsersIntegrationTest`. |
| R8.1 | Done, tested | `createSos` calls `MeshNode.originate` before any network step; `AppFlowTest.pressingSosCountsDownThenSavesTheRequest`; `MeshNodeTest` "decisive demo ...". |
| R8.2 | Needs real phones | `notify/Escalation.kt` `EscalationPlanner`, `LocalAlerts.sendSmsInBackground`, `SmsSentReceiver`; `RealModeLogicTest` "escalation: SMS first, retried after a minute until the network confirms it"; `FamilySmsTest`. Never sent with a SIM. |
| R8.3 | Needs real phones | `EscalationPlanner` `PLACE_CALL`, `LocalAlerts.placeCallInBackground`; `RealModeLogicTest` "escalation: only an automatic SOS calls, once, and only after the SMS". Never placed with a SIM. |
| R8.4 | Done, code only | `LocalAlerts.dialEmergency` uses `ACTION_DIAL`. The number table is tested by `RealModeLogicTest` "emergency numbers: known countries, case-insensitive, 112 otherwise". |
| R8.5 | Needs real phones | `MeshRuntime.uploadPending`, `gateway/ServerClient.kt`; backend `SyncServiceTest`; emulator run of `scripts/qa/app-e2e.ps1` recorded in `scripts/qa/README.md`. A relay phone that gains Internet was not tried. |
| R8.6 | Partial | `backend/src/main/kotlin/app/afterlight/backend/notify/NotificationService.kt` `onNewEnvelope`, `JdbcNotificationStore.claim`; `UsersIntegrationTest` "register, upload one SOS through three gateways, notify once"; `KafkaIntegrationTest` "an SOS uploaded by three gateways is notified once through Kafka". The default dispatcher contacts nobody (`NotificationDispatcherTest`). |
| R8.7 | Partial | `MeshRuntime.log` (in-memory `events`, 100 kept, 20 shown by `EventLog`), the escalation line and `real_uploaded_at` in `CitizenPanel`. Code only. |
| R9.1 | Done, tested | `ui/AfterlightAppUi.kt` `Tab`; `AppFlowTest` opens "Real" in five tests and uses the default Simulation tab in `simulationShowsTheMetroScenarioToTheRescuer`. |
| R9.2 | Partial | `MeshSimulation`, `SimulationScreen`; `MeshSimulationTest`. Labels: the banner, plus "(simulated)" on the watch source and the platform label only. |
| R9.3 | Partial | Real mode uses `MeshRuntime`, `LocationClues`, `ShakeMonitor`, `HealthReader`. Debug builds add a test reading (`HealthReader.writeTestHeartRate`, used by `AppFlowTest.watchPathAsksFirstAndNeedHelpCreatesTheSos`). |
| R10.1 | Partial | `RescuerTriage.summary`, `InboxCard`; `RescuerTriageTest`. The current-fix line has no source; the card shows hops, not relays. |
| R10.2 | Done, tested | `inbox_disclaimer` in `InboxCard`; `AppFlowTest.simulationShowsTheMetroScenarioToTheRescuer`; `RescuerTriageTest` "property: every summary ends with the disclaimer and a confirmed case is always LOW". |

## Deviations from the requirements

- R1.1: the app has no haptic feedback. The countdown text is announced through an assertive live region.
- R1.3: there is no "location unavailable" flag. The payload carries null fixes, the rescuer card says "No current position when the SOS was created" and the family SMS says "No known position."
- R1.4: while an SOS is active, a new one is refused instead of replacing it. Only the event log says so ("SOS already active").
- R1.5: the notice is at the top of Real mode. The Simulation tab, which opens first, says instead "Nothing here is a real emergency request."
- R2.2: "Delivery is not guaranteed until a rescuer confirms it." stays until a rescuer ACK, not only until the first peer.
- R3.2: priority is the `RescuerTriage` level ("Follow up first", "Follow up", "Already confirmed"), not the header `priority`, which is `HIGH` for every SOS. Created time is an age ("Pressed SOS 12 min ago"). The received time is recorded but not shown.
- R5.1: there is no consent step. The relay starts from "Turn on relay" and from the SOS button; the code comment says an SOS needs the relay to travel.
- R5.2: up to Android 12L, Nearby needs location permission (manifest comment, `SpikePermissions`). Without it the SOS is saved but cannot travel. From Android 13, location is optional.
- R6.1: Real mode shows counts and the event log, not neighbour names or outbox contents. The Radio test tab lists the peers of a separate test node (service id `app.afterlight.rescue`; the mesh uses `app.afterlight.rescue.mesh`).
- R6.2, R6.4: the demo mode is the Simulation tab. Real mode has no demo mode.
- R6.3: no fake transport exists. `MeshSimulation` calls `MeshSync.encounter` on three in-memory `MeshNode` instances.
- R7.1: the rescuer is a pairing (`AppSettings.rescuer`), not an entry in the contact list. It has no Remove button, but it can be missing, replaced by another code or erased. The server adds a rescue-center contact only when `RESCUE_CENTER_PHONE` is set.
- R7.2: contacts can also be typed in. The code comment says this works without a contacts app and allows the +country format.
- R8.2, R8.3: the phone does not check for a cellular signal. It hands the SMS to the radio and retries every 60 s until `SmsSentReceiver` gets `RESULT_OK`. The call also needs the optional `CALL_PHONE` permission.
- R8.4: the button shows the local number from `LocalAlerts.emergencyNumber`, so it reads "Call 911" only where the network or SIM country maps to 911, or when the user sets 911. The KDoc of `EmergencyNumbers` says countries that split police, ambulance and fire get 112, so the app never sends a call to the wrong service.
- R8.5: the server URL is blank by default and typed in Setup, so only phones whose user set it act as gateways. Only SOS, SIGHTING and ACK envelopes are uploaded.
- R8.6: the default `LoggingNotificationDispatcher` contacts nobody. Two app texts claim more: `real_uploaded_at` ("your contacts are being notified") and `setup_server_hint` ("this server notifies your contacts").
- R8.7: the path log is the general event log, kept in memory (100 entries, 20 shown). `CitizenPanel` adds an escalation status line without a time and "Reached the server at <time>".
- R9.2: the SIMULATION badge scrolls out of view; the selected bottom tab "Simulation" stays visible. Per value, only the watch source and the platform label say "(simulated)"; the simulated GPS fix, names and times carry no label.
- R9.3: debug builds add "Debug build: write a 42 bpm test reading to Health Connect" to Real mode. The reading is then shown, and can be sent as SOS evidence, with the app package as its source and no "simulated" label.
- R10.1: the "Position at SOS time" line has no source. The card shows hops ("2 hops" for A to B to C), not relays (1).
- R10.2: the closing line names the local emergency number in Real mode and 112 in the Simulation; a code comment in `SimulationScreen.kt` says the simulation shows the international GSM number. The action buttons follow the line.
