> **Written after the code (retro-spec), 2026-12-02.** `requirements.md` was written first, on 2026-11-23. The code was then built in chat-driven sessions and team commits, not by executing this task list. This document was reconstructed from the code and tests to record the as-built design, map it to the requirements and list the remaining work as open tasks.

# Design: location

## Overview

An SOS carries up to two location clues inside its encrypted payload: a current fix and the last known fix. Each fix has a source and the time it was measured. A phone that stores an SOS for the first time can sign a separate SIGHTING message with its own position. The rescuer card lists the clues with their ages, newest first, in lines such as `Last known position: <lat>, <lon> ±8 m, 14 min ago (GPS)` and `Received near "Platform 2" 1 min ago`. No line says where the person is now.

Most of R1–R4 exists in code. Stale marking (R4.2) and the BLE signal finder (R5) do not exist. Nothing has run on real phones: the tests are JVM tests plus instrumented tests on an Android emulator. GNSS behaviour without Internet, indoors or underground was never measured. The README section "Locating a person without Internet" still says "Design, not implemented yet"; this document describes the code as it is.

## Architecture

Core files are under `core/<module>/src/main/kotlin/app/afterlight/<module>/`. App files are under `app/src/main/kotlin/app/afterlight/rescue/`.

| Module and file | Location role |
|---|---|
| `core/protocol` (pure JVM), `Payload.kt` | `LocationSource`, `LocationFix`, `SosPayload`, `SightingPayload`, `PayloadCodec` |
| `core/crypto` (pure JVM), `PayloadSealer.kt` | HPKE sealing of a payload for 1–4 recipients, bound to the message id |
| `core/mesh` (pure JVM), `EnvelopeFactory.kt`, `MeshNode.kt` | SIGHTING envelope; `ReceiveOutcome.newSos` lists SOS messages stored for the first time |
| `core/lifesignal` (pure JVM), `RescuerTriage.kt` | Rescuer text lines, newest first |
| `app`, `sensors/Sensors.kt` | `LocationClues`: reads the platform `LocationManager`, keeps the last known fix |
| `app`, `mesh/MeshRuntime.kt`, `mesh/RelayService.kt` | Fixes into the SOS, sightings on receipt, `InboxItem`; foreground service with the location type |
| `app`, `ui/RealModeScreen.kt` | `InboxCard`, `FixedNodePanel`, sighting consent checkbox |
| `app`, `notify/FamilySms.kt`, `notify/LocalAlerts.kt` | Last known fix in the family SMS |
| `app`, `simulation/MeshSimulation.kt`, `simulation/SimulationScreen.kt` | One-phone metro scenario with simulated GPS |

There is no `core/location`, `core/domain`, `core/network`, Room, Hilt or Fused Location Provider. `AppSettings` keeps the fix in SharedPreferences and `SqliteMessageStore` keeps envelopes in SQLite. The gateway uploads sealed envelopes only; `backend/src` never references `PayloadCodec`, `SosPayload`, `SightingPayload` or `LocationFix`.

```mermaid
flowchart LR
    LM["LocationManager<br/>GPS and network providers"] --> LC["LocationClues<br/>AppSettings.lastKnownFix"]
    LC --> SOS["MeshRuntime.createSos<br/>SosPayload, sealed"]
    LC --> SMS["FamilySms.compose<br/>plain-text SMS to family"]
    SOS -->|Nearby| RELAY["Relay: MeshRuntime<br/>forwards the SOS, may sign a sighting"]
    RELAY -->|Nearby| RESC["Rescuer: MeshRuntime.refresh<br/>InboxItem"]
    RESC --> UI["RescuerTriage.summary<br/>InboxCard"]
```

The diagram shows the relayed path. An SOS can also reach the rescuer directly.

## Components and interfaces

- **`LocationClues`** (`sensors/Sensors.kt`)
  - `start()` reads `getLastKnownLocation` and registers updates every 60 s (`UPDATE_MILLIS`) for `GPS_PROVIDER` and `NETWORK_PROVIDER`. It skips a provider that is disabled or already registered. `stop()` removes the listener.
  - Private `remember(location)` stores a fix only if it is newer than the stored one. The source is `GNSS` for the GPS provider and `NETWORK` otherwise, and `measuredAtMillis` is `Location.time`.
  - `currentFix(nowMillis)` returns the stored fix when it is 0 to 2 min old (`FRESH_MILLIS`), else null. `lastKnownFix()` returns the stored fix.
- **`MeshRuntime`** (`mesh/MeshRuntime.kt`)
  - `start()` calls `location.start()`, the 15 s `tick()` calls it again, and `stop()` calls `location.stop()`. Nothing else starts `LocationClues`.
  - Private `createSos` builds `SosPayload(trigger, name, location.currentFix(now), location.lastKnownFix(), evidence)` and seals it for the paired rescuer (or this device's own key if none is paired) plus paired people.
  - Private `onFrame` calls `createSighting` for each `outcome.newSos`. Private `refresh()` groups SIGHTING messages by `refersTo` and puts those this device can open into `InboxItem.sightings`.
  - Private `createSighting` returns unless the SOS's `recipientKeyId` is the paired rescuer's. A fixed node (`Role.FIXED_NODE`) uses `AppSettings.fixedNodePosition` and `fixedNodeLabel` (blank becomes "Fixed node"). Any other phone signs only when `AppSettings.sightingsConsent` is true, with `location.currentFix(now)?.coarsened()` and the label "Passing phone". The `SightingPayload` is sealed for the rescuer key only.
- **`RelayService`** (`mesh/RelayService.kt`) starts the foreground service with the `location` type when a location permission is granted. If Android refuses that type, it retries with `connectedDevice` only.
- **`EnvelopeFactory.sighting(sos, encryptedPayload, nowMillis)`** (`core/mesh`) builds a new envelope signed by this node, with `refersTo = sos.id`, the SOS's `recipientKeyId` and priority `NORMAL`. The SOS envelope is not changed.
- **`RescuerTriage.assess` and `rank`** (`core/lifesignal`) build the card text from `TriageInput`, which has no arrival-time field.
  - Location lines: `Position at SOS time: <fix>, <age>`, `No current position when the SOS was created`, `Last known position: <fix>, <age> (GPS|network|fixed node)` and `Received near "<label>" <age>[, <fix>]`, where `<fix>` is `<lat>, <lon> ±<m> m`. A sighting's age uses `SightingPayload.receivedAtMillis`, the time the node received the SOS.
  - All lines, including the trigger and wearable readings, are sorted by their time, newest first, and `DISCLAIMER` comes last. For an unconfirmed SOS with no current fix and no sighting fix, the reasons add "No current position: search starts from the last clue".
- **`Inbox` and `InboxCard`** (`ui/RealModeScreen.kt`) rank cards with `RescuerTriage.rank(items.map { it.toTriage() }, now)`. A card shows the summary without its last line, then the hop count and the localized `inbox_disclaimer`. `now` is refreshed every 30 s so ages keep moving.
  - The strings `inbox_current_fix`, `inbox_last_fix`, `inbox_sighting`, `inbox_no_current_fix`, `source_gnss`, `source_network` and `source_fixed` in `res/values/strings.xml` are not referenced by any Kotlin code. The card text comes from `RescuerTriage`, in English.
  - `InboxItem.receivedAtMillis` is not displayed. Arrival time belongs to sos-management R3.2, outside this spec.
- **`FixedNodePanel`** saves the label and copies `location.lastKnownFix()` with source `FIXED_NODE` as the configured position. **`SetupPanel`** shows the consent checkbox (`setup_sightings_consent`, "about 1 km") for every role except fixed node, and tells citizens that the family SMS includes the last known position (`setup_family_sms_position`).
- **`FamilySms.compose`** (`notify/FamilySms.kt`) is called through `LocalAlerts.smsText` by `MeshRuntime.escalationTick` and by the "Text my contacts" button. It writes `Last known position: <lat>,<lon> (±<m> m, <source>, measured <date time>).` or `No known position.`, with five decimals and `Locale.ROOT`.
- **`MeshSimulation`** (`simulation/MeshSimulation.kt`) gives Ana a simulated GNSS fix 12 min old and no current fix. When relay B first stores the SOS, `signSighting` adds a sighting labelled `Platform 2, Central station (simulated)`. `SimulationScreen` shows a "SIMULATION" badge and a banner saying the radio, the clock, GPS and the watch are simulated, and it reuses `InboxCard`. The GPS line itself carries no "simulated" tag.

## Data models

- `LocationFix(latitudeE7, longitudeE7, accuracyMeters, source, measuredAtMillis)`: degrees times 10^7 as `Int`. `init` rejects latitude beyond ±90°, longitude beyond ±180° and accuracy outside 0–100 000 m. `LocationFix.of(...)` converts from degrees.
- `coarsened(gridE7 = PASSENGER_GRID_E7)` snaps the position to the centre of a 0.01° cell and widens the accuracy to at least the cell size (1113 m).
- `LocationSource`: `GNSS(1)`, `NETWORK(2)`, `FIXED_NODE(3)`. Wire codes are never reused.
- `SosPayload.currentFix: LocationFix?` and `SosPayload.lastKnownFix: LocationFix?`. A null `currentFix` is the "no current fix" mark.
- `SightingPayload(receivedAtMillis, nodeLabel, fix: LocationFix?, fixedNode)`, with the label at most 64 UTF-8 bytes.
- `PayloadCodec`: u8 version, u8 kind (1 SOS, 2 SIGHTING). An optional fix is a u8 flag, then i32 latE7, i32 lonE7, i32 accuracy, u8 source, i64 measuredAt. Decoding returns null on unknown codes, out-of-range values, bad UTF-8, truncation or trailing bytes.
- `EnvelopeHeader` has no location field. A SIGHTING header has `refersTo` set to the SOS id and the SOS's `recipientKeyId`. It expires with the SOS but lives at least 60 s (`coerceAtLeast(MIN_ACK_TTL_MILLIS)`), so in the last minute of an SOS a new sighting outlives it by up to 60 s.
- `AppSettings.lastKnownFix` is one set of SharedPreferences keys (`last_lat`, `last_lon`, `last_acc`, `last_src`, `last_at`), overwritten by each newer fix. `fixedNodePosition`, `fixedNodeLabel` and `sightingsConsent` (default false) are in the same file, and `AppSettings.erase()` clears them all. Stored SOS and sighting envelopes also hold sealed fixes; `MeshNode.purgeExpired` deletes them after expiry.
- `InboxItem(sosId, createdAtMillis, receivedAtMillis, hops, acknowledged, payload: SosPayload?, sightings: List<SightingPayload>, fromPerson)`.

## Error handling

- No location permission, no `LocationManager`, or a disabled provider: `LocationClues.start()` returns or skips that provider. Each tick calls it again, so a later grant or a provider switched on is picked up. Provider calls run in `runCatching`. Up to Android 12L the radio itself needs location permission (`SpikePermissions.required`); from Android 13 it is optional.
- The SOS is created without location too. With nothing stored, both fixes are null. A fix stored before the permission was removed is still sent as the last known fix, with its real age, because `lastKnownFix()` does not check permission. With the relay off, nothing reads new fixes, so an SOS created then carries the fix stored while the relay last ran.
- A fix older than the stored one is ignored. Accuracy is clamped to 0–100 000 m.
- A payload that does not decode gives null. If this device cannot open an SOS, `InboxItem.payload` is null and the card says "Details are encrypted for another rescuer". A sighting it cannot open is left out. `MeshRuntime.open` caches the result per message id.
- `createSighting` catches exceptions and logs only the exception class. `createSos` reports `RuntimeProblem.SOS_FAILED`. No `MeshRuntime` event line contains coordinates.
- Ages compare the rescuer's clock with times measured on other phones. Clock differences between phones are not corrected, and a negative age is shown as "less than a minute ago".
- Any phone that has the rescuer's pairing code can seal and sign a sighting, and the card shows it like any other. The app never marks a sighting as unverified; only the server dashboard column is titled "Sightings (unverified)" (`docker/dashboard/index.html`). The "trusted infrastructure" keys for fixed nodes described in the README are not built.

## Testing strategy

`./gradlew test` runs the JVM tests. `./gradlew :app:connectedDebugAndroidTest` runs the instrumented tests, so far only on an emulator.

| Test | What it shows |
|---|---|
| `core/protocol/src/test/kotlin/app/afterlight/protocol/PayloadCodecTest.kt` | Properties: any SOS or sighting payload, with or without fixes, round-trips exactly; every truncation and trailing bytes are rejected; a coarsened fix stays within one grid cell and never claims better accuracy. Examples: nearby positions coarsen to one point; an out-of-range latitude is rejected. |
| `core/crypto/src/test/kotlin/app/afterlight/crypto/PayloadSealerTest.kt` | A non-recipient cannot open a payload. A payload moved to another message id does not open. A flipped byte makes it unreadable. |
| `core/mesh/src/test/kotlin/app/afterlight/mesh/SightingAndLimitsTest.kt` | Metro scenario: the last known fix and a fixed-node sighting reach the rescuer, `currentFix` stays null, and the passenger cannot open the SOS. `newSos` lists an SOS only once. A sighting gets the SOS's expiry and recipient. A flood of sightings cannot evict a stored SOS. |
| `core/lifesignal/src/test/kotlin/app/afterlight/lifesignal/RescuerTriageTest.kt` | Metro case: the first line is `Received near "Platform 2" 1 min ago` and the last is the disclaimer. Properties: no line contains a forbidden word such as "safe", "alive" or "dead"; every summary ends with the disclaimer. |
| `app/src/test/kotlin/app/afterlight/rescue/simulation/MeshSimulationTest.kt` | In the simulation the rescuer gets `currentFix = null`, a last fix exactly 14 min old and the platform sighting. |
| `app/src/test/kotlin/app/afterlight/rescue/notify/FamilySmsTest.kt` | The SMS shows accuracy, source and measurement time, or "No known position"; the text is the same in five locales; coordinates read back within 1e-5. |
| `app/src/androidTest/kotlin/app/afterlight/rescue/AppFlowTest.kt` (emulator) | `simulationShowsTheMetroScenarioToTheRescuer` finds `Received near "Platform 2, Central station (simulated)"` and `No current position` on screen. `relayStartsAsForegroundServiceWithoutCrashing` starts the relay with location permission granted; it checks no fix. |

Not covered by any automated test: `LocationClues` (freshness window, ignoring older fixes, start and stop), the fix wiring in `MeshRuntime.createSos`, the conditions in `MeshRuntime.createSighting`, `FixedNodePanel`, the consent checkbox, and the source text on the rescuer's fix lines. The three candidate properties in `requirements.md` are not property tests: order and age are checked by single examples, and "no encoded location outside the encrypted payload" is not checked directly. Not measured on real phones: GNSS without Internet (time to first fix, indoors, underground), the network provider offline, approximate-only permission, updates with the screen off, and a real SMS.

## Requirement coverage

| ID | Status | Evidence |
|---|---|---|
| R1.1 | Done, code only | `app/src/main/kotlin/app/afterlight/rescue/sensors/Sensors.kt` (`LocationClues.currentFix`, 2 min window), used by `MeshRuntime.createSos`. No test. |
| R1.2 | Done, tested | `core/mesh/src/test/kotlin/app/afterlight/mesh/SightingAndLimitsTest.kt` metro scenario (`lastKnownFix` arrives unchanged); `app/src/test/kotlin/app/afterlight/rescue/simulation/MeshSimulationTest.kt` manual path (last fix 14 min old). The wiring in `createSos` is code only. |
| R1.3 | Done, tested | `SightingAndLimitsTest` and `MeshSimulationTest` (`currentFix` null at the rescuer); `app/src/androidTest/kotlin/app/afterlight/rescue/AppFlowTest.kt` `simulationShowsTheMetroScenarioToTheRescuer` ("No current position", emulator). |
| R1.4 | Partial | Mesh: `SightingAndLimitsTest` (the passenger cannot open the SOS) and `core/crypto/src/test/kotlin/app/afterlight/crypto/PayloadSealerTest.kt`. Not met by the family SMS: `app/src/main/kotlin/app/afterlight/rescue/notify/FamilySms.kt` sends the last known fix in plain text (`FamilySmsTest`). |
| R2.1 | Needs real phones | `Sensors.kt` (`LocationClues.start`, `stop`, 60 s updates) called from `MeshRuntime.start`, `tick` and `stop`. No test; never run with a real GNSS fix. |
| R2.2 | Done, code only | `app/src/main/kotlin/app/afterlight/rescue/data/AppSettings.kt` (`lastKnownFix`, one value) and `LocationClues.remember`. No test. |
| R3.1 | Partial | `SightingAndLimitsTest` ("newSos lists an SOS only the first time it is stored", "a sighting never outlives its SOS and is addressed to the same recipient"); `core/protocol/src/test/kotlin/app/afterlight/protocol/PayloadCodecTest.kt` (coarsening). `app/src/main/kotlin/app/afterlight/rescue/mesh/MeshRuntime.kt` `createSighting` is code only; see Deviations. |
| R3.2 | Done, tested | `core/lifesignal/src/test/kotlin/app/afterlight/lifesignal/RescuerTriageTest.kt` metro case (`Received near "Platform 2" 1 min ago`); `AppFlowTest` (emulator). |
| R4.1 | Partial | `core/lifesignal/src/main/kotlin/app/afterlight/lifesignal/RescuerTriage.kt` computes ages from measurement time; `RescuerTriageTest` metro case checks one age. The current-fix line has no source, and no test checks a source on the card. |
| R4.2 | Not done | No stale threshold or stale mark in `app/src` or `core`. |
| R4.3 | Done, tested | `RescuerTriage.summary` sorts newest first; `RescuerTriageTest` "metro case: … newest clue first" checks the first line only. No property test. |
| R5.1, R5.2 | Not done | No `BluetoothLeAdvertiser`, `BluetoothLeScanner` or RSSI code in the repository. The README Status section lists the BLE signal finder as not built. |

## Deviations from the requirements

- **R1.4.** The family SMS carries the last known fix (coordinates, accuracy, source, measurement time) in plain text. The automatic escalation and the "Text my contacts" button send it. The Setup screen tells the person (`setup_family_sms_position`). Mesh messages still carry fixes only inside sealed payloads.
- **R1.1, R1.3.** No separate "no current fix" field exists: a null `currentFix` means it, and the card says "No current position when the SOS was created". The current fix is the stored last known fix when it is at most 2 min old, so a fresh SOS carries the same fix in both fields. `createSos` does not request a new fix.
- **R3.1 (mesh-network R9.1).** Only a phone paired with the SOS's rescuer signs a sighting. The comment on `createSighting` gives the reason: the node must know the public key the SOS is addressed to. A fixed node without a configured position, or a consenting phone without a current fix, still signs a sighting with `fix = null`, although R9.1 asks for one only when the node knows its position.
- **R4.1.** The "Position at SOS time" line shows no source, although the `RescuerTriage` KDoc says every clue is summarised with its source.
