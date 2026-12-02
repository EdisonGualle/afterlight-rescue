# AFTERLIGHT RESCUE

**When the network dies, the signal doesn't.**

AFTERLIGHT RESCUE is an experimental Android prototype that carries an SOS from phone to phone without Internet or cellular coverage. Each phone stores the encrypted request and hands it to the next phone it meets (store-carry-forward), until it reaches a paired rescuer. When any phone carrying the SOS finds Internet, an optional server notifies the person's emergency contacts. Built for the Kiroween 2026 hackathon, Frankenstein category.

> **Not a certified rescue system.** It complements, and never replaces, calling emergency services or your phone's built-in emergency SOS. Delivery is not guaranteed.

## Objective

AFTERLIGHT RESCUE combines offline mesh networking (Bluetooth and peer-to-peer), smartphones, smartwatches and wearable sensors to help people ask for help during disasters, when Internet and cellular networks are down. It relays SOS alerts between nearby devices, uses wearable and phone signals as evidence to help responders prioritise, and keeps human responders in control of every decision.

### The end-to-end flow we are building

1. **The person asks for help.** One tap on the SOS button. The SOS is signed, encrypted for the rescuer and stored on the phone, so it survives an app restart.
2. **Or the app asks first.** If a wearable reports an abnormal reading (for example a low heart rate), the phone and watch ask "Are you OK?". If nobody answers before a short countdown ends, the app sends an SOS marked "automatic: no response". A missing reading means "no data since…", never an alarm by itself.
3. **The SOS hops from phone to phone over Bluetooth and Wi-Fi Direct**, with no Internet, until it reaches a rescuer node or a phone with Internet. Relays carry it but cannot read it.
4. **Any phone that finds Internet uploads the SOS automatically.** The server looks up the owner by their signing key and notifies their emergency contacts. The rescuer is always a default contact.
5. **When the person's own phone has a cellular signal**, it also sends an SMS and calls their family, and offers a one-tap "Call 911" button that opens the dialer. Android does not let apps call emergency numbers automatically, so a human always places that call.
6. **The rescuer sees evidence, not verdicts:** last known location and its age, the fixed node or phone that received the SOS, wearable readings with their measurement time, strong shaking as context for an earthquake, and how many phones relayed it. The app never says a person is safe, injured, alive or dead.
7. **The rescuer decides** and confirms with a signed ACK that stops the SOS from spreading.

### Two modes

| Mode | Purpose |
|---|---|
| **Simulation** | Runs the whole flow on one phone with virtual devices, so judges can see every step. Every simulated value is labelled "SIMULATED". |
| **Real** | The SOS button and the rescuer inbox, over real radios between real phones. |

### Design rules that keep the objective honest

- Explicit requests ("I need help") always win. Sensor data adds evidence; it never confirms that someone is fine.
- Every datum shows its source and the time it was measured, not the time it arrived.
- An automatic SOS needs two conditions together: an abnormal reading **and** no answer to an explicit question.
- Strangers' phones are carriers only. They never see the content, the location or the contacts.

## Roadmap

| Phase | Scope | Verified by | State |
|---|---|---|---|
| 1 | Objective, specs and design docs | Review | Done |
| 2 | Protocol: SOS and sighting payloads (location, evidence), sighting message type | Property-based tests | Done |
| 3 | Payload encryption for one or more recipients | Unit tests | Done |
| 4 | Risk and escalation engine (pure function, no Android) | Property-based tests | Done |
| 5 | Mesh: sightings, flood limits, space reserved for SOS, radio session protocol | Property-based tests | Done |
| 6 | Server: registration by signing key, contact lookup, one notification per SOS | Unit and integration tests | Done |
| 7 | Android: persistence, identity, real mode, SOS button, countdown, contacts, location, gateway upload | Build and lint, then tests on real phones | Builds; phone tests pending |
| 8 | Simulation of the full flow for judges | JVM tests and manual run | Done; manual run pending |
| 9 | Three-phone test, video, submission | Recorded evidence | Pending |

Persistence uses plain SQLite behind the `MessageStore` port instead of Room, to keep the build free of annotation processing. Only `app/.../data/SqliteMessageStore.kt` would change to switch.

## Status

Work in progress (started 2026-11-23).

Last update 2026-12-02. 141 unit and property tests (`./gradlew test`) and 35 integration tests (`./gradlew :backend:integrationTest`) pass, and Android lint reports no errors.

| Part | State |
|---|---|
| `core/protocol`: signed envelope format, SOS and sighting payloads (location, evidence), registration message | Done, property-tested |
| `core/crypto`: payload encryption for 1–4 recipients (HPKE, RFC 9180, via Tink) | Done, tested |
| `core/lifesignal`: risk and escalation rules (ask, countdown, automatic SOS only with no answer) | Done, property-tested |
| `core/mesh`: store-carry-forward engine, radio session protocol, sightings, flood limits | Done, property-tested |
| `backend`: sync server, registration by signing key, encrypted contacts, one notification per SOS | Done, tested against real PostgreSQL. Notifications go to a logging dispatcher until an SMS or push provider is configured |
| `app` Simulation mode: full metro scenario and watch path for judges | Done, tested on the JVM |
| `app` Real mode: SOS button, persistence, device keys, Nearby mesh, sightings, location clues, gateway upload, dialer, SMS (with the last known position) and call to family | Builds; **not yet tested on real phones** |
| `app` Watch path safety: no automatic SOS unless "Are you OK?" could be shown (notifications allowed) | Done, property-tested |

Added since: Kafka event flow with a transactional outbox, rescue-center dashboard, one-command Docker stack, real watch monitoring through Health Connect, automatic SMS with retry and a call for automatic SOS, emergency number by country, QR pairing, family pairing and "Are you OK?" check-ins over the mesh, rule-based rescuer triage, and protection against inflated hop counts. Tested: 142 JVM tests (11 against real PostgreSQL and Kafka) and 15 instrumented tests on an Android 16 emulator.

Needs third parties or hardware, not built: an SMS or push provider for server notifications (needs an account; the server logs a ready notification today), radio tests between real phones, an LLM to rephrase the triage summary, the BLE signal finder, and measured behaviour under Android battery saving (Doze). The minified release build (R8) is configured but off until its instrumented tests pass.

## Locating a person without Internet

> **Design, not implemented yet.** This section describes the planned behaviour. The Status table above shows what exists today.

GNSS (GPS) works without Internet, but not underground or under rubble. AFTERLIGHT therefore never relies on one position. It combines several location clues, and every clue carries its source and the time it was measured. The rescuer always sees "was near X at time T, according to Y", never "is at X".

### Example: SOS in a metro tunnel

1. **10:30, Ana enters Central station.** Her phone gets a GNSS fix and keeps it as her *last known location*.
2. **10:42, Ana triggers an SOS in the tunnel.** There is no satellite signal, so the SOS carries the last known fix (10:30) and states that no current fix is available.
3. **10:43, the SOS reaches the fixed node on platform 2** (or a passenger's phone that had a fix). That node signs a *sighting*: "I received SOS `<id>` at 10:43, and my position is platform 2, Central station".
4. **The rescuer sees:**
   - Last known location of Ana: Central station entrance, 12 min ago (GNSS, ±8 m)
   - SOS received near node "Platform 2, Central station" at 10:43 (fixed node)
   - No current GNSS fix (no satellite signal)
5. **On site, the rescuer uses the signal finder.** The screen shows whether Ana's Bluetooth signal gets stronger or weaker, like an avalanche beacon, to find her in a carriage or under rubble.

### Location sources

| Source | Needs Internet | Works where | Typical accuracy | Signed by |
|---|---|---|---|---|
| Current GNSS fix | No | Outdoors | 5–10 m. Without Internet there is no assistance data, so the first fix can take from 30 s to a few minutes | The person in distress |
| Last known GNSS fix | No | Anywhere a fix was taken before | As measured, plus its age | The person in distress |
| Fixed node sighting | No | Stations, buildings with installed nodes | The node's configured position, within Bluetooth range | The fixed node |
| Passenger phone sighting (opt-in) | No | Wherever that phone has a fix | Its fix plus Bluetooth range; reported coarse to protect the passenger | The receiving phone |
| Signal finder | No | Last metres, rubble | A few metres, noisy | Not transmitted; shown on the rescuer's phone only |

### Technical design

- **Location fix.** Each fix is `{latitude, longitude, accuracyMeters, source, measuredAtMillis}`. It travels inside the encrypted SOS payload, so relays carry it but cannot read it. The phone refreshes the last known fix periodically while the node runs and stores it locally.
- **Sightings.** A sighting is a separate message type that references the SOS id and is signed by the node that received the SOS. The SOS itself is never modified, so its signature stays valid. Sightings are encrypted for the same rescuer and travel back through the mesh like any other message.
- **Fixed nodes.** These are always-on, mains-powered Android devices with a configured label and position (for example "Platform 2, Central station"). Their signing keys are registered as trusted infrastructure, so a forged sighting from an unknown key is shown as unverified.
- **Signal finder.** The phone in distress emits a short BLE advertisement with a rotating identifier that only paired rescuers can resolve. The rescuer's app reads the signal strength (RSSI) and shows the trend over time. It does not show a distance, because RSSI changes with walls, bodies and phone orientation.
- **Display rules.** Every clue shows its source and its age. A clue older than a threshold is visibly marked as stale. Sightings show the node's position, not the person's.

### Limits

- No source gives an exact position underground. The result is an area plus a time, which narrows the search but does not replace it.
- Background location access is restricted on Google Play. The hackathon demo uses a direct APK install; a store release needs Google's review.
- Passenger sightings reveal where the passenger was. They are opt-in and coarse, and fixed nodes do not have this problem.

## Repository layout

| Path | Contents |
|---|---|
| `.kiro/` | Kiro specs, steering, hooks and a custom review agent |
| `core/protocol/` | Pure Kotlin module shared by the app and the backend: wire formats and acceptance rules |
| `core/crypto/` | Payload encryption (HPKE via Tink) |
| `core/lifesignal/` | Wellbeing and escalation rules, a pure function |
| `core/mesh/` | Mesh engine and radio session protocol, no Android imports |
| `app/` | Android app: Simulation, Real and Radio test tabs |
| `backend/` | Optional sync server, see [backend/README.md](backend/README.md) |
| `docker/` | Docker Compose stack for the backend |
| `docs/` | Planning and analysis notes (mostly in Spanish) |

## Server stack: one command

```powershell
.\scripts\up.ps1          # Windows. Stop with: .\scripts\up.ps1 -Down
./scripts/up.sh           # Linux/macOS. Stop with: ./scripts/up.sh --down
```

The first run creates `docker/.env` with random secrets (git-ignored), then starts four containers and waits until all are healthy:

| Service | Role | Port |
|---|---|---|
| `db` | PostgreSQL 17: envelopes, users, encrypted contacts, outbox | not published |
| `kafka` | Apache Kafka 4.4 (KRaft, single node) | not published |
| `backend` | Spring Boot API for phones | `127.0.0.1:8180` |
| `dashboard` | Rescue-center web panel (nginx), token in `DASHBOARD_TOKEN` | `127.0.0.1:8181` |

Event flow: a phone uploads an SOS, the backend stores it and an outbox event in one transaction, a relay publishes the event to the Kafka topic `afterlight.envelopes.accepted`, and a consumer notifies the person's contacts once. If Kafka is down, events wait in PostgreSQL. Records that cannot be processed go to `afterlight.envelopes.accepted.DLT`. The dashboard shows routing metadata only; it cannot show names, positions or readings, because they are encrypted for the paired rescuer.

To let phones on the same Wi-Fi upload, set `BACKEND_BIND=0.0.0.0` in `docker/.env`. Check the running stack end to end with `./gradlew :backend:liveTest`.

## Build and test

Requirements: JDK 17 or newer (Android Studio's bundled JDK works) and Docker for integration tests.

```bash
./gradlew test                       # unit and property-based tests, no Docker needed
./gradlew :backend:integrationTest   # integration tests against real PostgreSQL and Kafka (Docker)
./gradlew :app:connectedDebugAndroidTest --no-configuration-cache   # on an emulator or phone
```

## Third-party software

Built on standard open-source libraries (Kotlin, Spring Boot, Google Tink, Kotest, PostgreSQL, Flyway, Testcontainers). No code from projects started before the hackathon submission period is included.

## License

[Apache License 2.0](LICENSE)
