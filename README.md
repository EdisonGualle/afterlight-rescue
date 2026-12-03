<div align="center">

# AFTERLIGHT RESCUE

### When the network dies, the signal doesn't.

An Android prototype that carries an SOS from phone to phone when there is no Internet and no cellular coverage, until it reaches a rescuer.

![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-one%20command-2496ED?logo=docker&logoColor=white)
![License](https://img.shields.io/badge/License-Apache%202.0-blue)
![Kiroween 2026](https://img.shields.io/badge/Kiroween%202026-Frankenstein-FFB347)

</div>

> [!IMPORTANT]
> **This is not a certified rescue system.** It complements, and never replaces, calling emergency services or your phone's built-in emergency SOS. Delivery is not guaranteed until a rescuer confirms it.

<table>
  <tr>
    <td align="center"><img src="docs/pitch/screenshots/01-simulation-start.png" width="200" alt="Simulation tab with three virtual phones"></td>
    <td align="center"><img src="docs/pitch/screenshots/02-simulation-a-meets-b.png" width="200" alt="The SOS reaches the platform node"></td>
    <td align="center"><img src="docs/pitch/screenshots/04-real-mode.png" width="200" alt="Real mode with the SOS button"></td>
    <td align="center"><img src="docs/pitch/screenshots/03-rescuer-inbox.png" width="260" alt="What the rescuer receives"></td>
  </tr>
  <tr>
    <td align="center"><sub>Simulation: three virtual phones</sub></td>
    <td align="center"><sub>The SOS hops to a nearby phone</sub></td>
    <td align="center"><sub>Real mode: one SOS button</sub></td>
    <td align="center"><sub>The rescuer sees evidence, not verdicts</sub></td>
  </tr>
</table>

**Pitch deck:** [view the slides (PDF)](docs/pitch/afterlight-rescue-pitch.pdf) · [download the PowerPoint](docs/pitch/afterlight-rescue-pitch.pptx) (11 slides, with speaker notes)

## Contents

- [The idea in one minute](#the-idea-in-one-minute)
- [How it works](#how-it-works)
- [Quick start](#quick-start)
- [Demo script](#demo-script)
- [Architecture](#architecture)
- [Status](#status)
- [Limitations](#limitations)
- [FAQ](#faq)
- [Troubleshooting](#troubleshooting)
- [Locating a person without Internet](#locating-a-person-without-internet)
- [Built with Kiro](#built-with-kiro)

## The idea in one minute

**The problem.** In an earthquake, a flood or a metro tunnel, the network goes down exactly when people need it most. A person cannot ask for help, and rescuers do not know where that person was or how old that information is.

**The idea.** Every phone nearby becomes a link in a chain. The SOS is stored on the phone, handed to the next phone that comes into range, and carried until it reaches a rescuer. This is called *store-carry-forward*. No Internet, cellular coverage or central server is needed for this core path.

**A short story.** Ana is in a metro tunnel with no signal and no GPS. She presses SOS. When her train reaches the platform, a fixed relay phone installed there receives the SOS and signs where and when it got it. Later, a rescuer on their round walks past that relay and collects the SOS. Ana was never in range of the rescuer. The rescuer sees "received near Platform 2, 5 min ago; last GPS position 19 min ago", decides, and confirms with a signed receipt.

**What makes it trustworthy:**

- Relays carry the SOS but **cannot read it**. It is encrypted for the paired rescuer and signed by the sender.
- Every fact shown to a rescuer carries **its source and its age**.
- The app **never** says a person is safe, injured, alive or dead. It shows evidence and lets a human decide.
- The app **never** calls an emergency number by itself. It opens the dialer and a person places the call.

## How it works

```mermaid
flowchart LR
    A["Phone A<br/>Ana presses SOS"] -->|Bluetooth / Wi-Fi Direct| B["Phone B<br/>relay or fixed node"]
    B -->|Bluetooth / Wi-Fi Direct| C["Phone C<br/>paired rescuer"]
    C -.->|signed ACK travels back| B
    B -.->|signed ACK| A
    B -->|if B finds Internet| S[("Optional server")]
    S --> D["Rescue-center dashboard<br/>routing metadata only"]
```

1. **The person asks for help.** One tap on SOS. The SOS is signed, encrypted for the paired rescuer and saved on the phone, so it survives an app restart.
2. **Or the app asks first.** If a watch reports an out-of-range reading (for example a low heart rate), the phone asks "Are you OK?". Only if nobody answers before a short countdown ends does the app send an SOS, labelled "automatic: no response". A missing reading means "no data since…", never an alarm.
3. **The SOS hops from phone to phone** over Bluetooth and Wi-Fi Direct (Google Nearby Connections), with no Internet, until it reaches a rescuer or a phone with Internet.
4. **Any phone that finds Internet uploads it** to the server set on that phone, if one is set. The server can notify the person's registered contacts once an SMS or push provider is configured. Without a provider, which is the case in this demo, it only writes the notification to its log.
5. **If the person's own phone has a cellular signal,** it also texts and calls their family and offers a one-tap "Call 911" button. The number depends on the country.
6. **The rescuer sees evidence, not verdicts:** where and when a node received the SOS, the last known position with its accuracy and age, wearable readings with their measurement time, strong shaking as context only, and how many phones relayed it.
7. **The rescuer decides** and confirms with a signed ACK. The ACK travels back and stops the SOS from spreading.

### Delivery states

The sender's phone never claims more than it can prove:

| State | Meaning |
|---|---|
| Saved on this phone | Stored on the sender's phone |
| Received by a nearby phone | A neighbouring phone confirmed it stored the SOS (one hop only) |
| Received by a rescuer | A signed ACK came back from the paired rescuer |
| Expired | Past its expiry time |

### The app's three tabs

| Tab | Purpose |
|---|---|
| **Simulation** | Runs the whole flow on one phone with three virtual devices, so anyone can see every step. It uses the real mesh engine, real signatures, real encryption and the real wellbeing rules. Radio, clock, GPS and watch are simulated and labelled "SIMULATED". |
| **Real** | The SOS button, relay, rescuer inbox, pairing by QR code, emergency contacts and watch monitoring, over real radios between real phones. |
| **Radio test** | A raw test of the radio link between two phones. It does not send emergency requests. |

Each phone picks a role on first use: **person** (may need help), **rescuer** (responds to requests) or **fixed relay** (installed at a known place such as a station).

## Quick start

### What you need

| For | You need |
|---|---|
| Server and dashboard | [Docker Desktop](https://www.docker.com/products/docker-desktop/), running. Nothing else: the backend is built inside Docker. |
| Android app | [Android Studio](https://developer.android.com/studio) with Android SDK 36. The build needs **JDK 21**, and Android Studio's bundled JDK works. |
| Running the app | An emulator with a **Google Play** system image (API 36), or an Android 8.0+ phone with Google Play services. |
| Real radio tests | Two or three physical phones. Emulators have no Bluetooth radios. |

### 1. Clone

```bash
git clone https://github.com/EdisonGualle/afterlight-rescue.git
cd afterlight-rescue
```

### 2. Start the server stack (optional, one command)

```powershell
.\scripts\up.ps1          # Windows. Stop with: .\scripts\up.ps1 -Down
./scripts/up.sh           # Linux/macOS. Stop with: ./scripts/up.sh --down
```

The first run creates `docker/.env` with random secrets. That file is git-ignored, so keep it private. The script starts four containers and waits until all of them are healthy:

| Service | Role | Address |
|---|---|---|
| `db` | PostgreSQL 17: envelopes, users, encrypted contacts, outbox | internal only |
| `kafka` | Apache Kafka 4.4 (KRaft, single node) | internal only |
| `backend` | Spring Boot API for phones | http://127.0.0.1:8180 |
| `dashboard` | Rescue-center web panel | http://127.0.0.1:8181 |

Open the dashboard and paste the `DASHBOARD_TOKEN` value from `docker/.env`. To check the running stack end to end, run `./gradlew :backend:liveTest`.

### 3. Build and install the app

Open the project in Android Studio and press **Run**, or use the command line:

```powershell
# Windows, using Android Studio's bundled JDK 21
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :app:installDebug
```

```bash
# macOS / Linux (JAVA_HOME must point to a JDK 21)
./gradlew :app:installDebug
```

The APK is also written to `app/build/outputs/apk/debug/app-debug.apk`.

### 4. Connect the app to the server (optional)

In the **Real** tab, choose a role, scroll to **Setup** and set **Sync server**:

| Where the app runs | Server address |
|---|---|
| Android emulator | `http://10.0.2.2:8180` (the emulator's alias for your computer) |
| Phone on the same Wi-Fi | `http://<your-computer-ip>:8180`, after setting `BACKEND_BIND=0.0.0.0` in `docker/.env` and running `up` again |

Plain `http://` works only in the debug build. Release builds require HTTPS.

## Demo script

**On one phone or an emulator, with no setup:**

1. Open the **Simulation** tab.
2. Tap **A asks for help**. Phone A saves a signed, encrypted SOS.
3. Tap **A and B meet**. The platform node B receives it and signs a *sighting* (where and when it received it).
4. Tap **B and C meet**. Rescuer C receives it and sees the evidence card.
5. Tap **C confirms receipt**. The signed ACK is recorded and the log shows every step.
6. Tap **Start over** to run it again.

**On two or three real phones, with no Internet:**

1. Install the app on every phone. Give phone C the **rescuer** role and phone A the **person** role.
2. On phone C, open **Your pairing code** in the Real tab. On phone A, in **Setup**, tap **Scan QR** next to the rescuer pairing code and scan it. Check that the fingerprint matches on both screens, then tap **Save rescuer**.
3. Turn on the relay on every phone, keep A away from C, and press **SOS** on A.
4. Bring A near B, then B near C. A shows "Received by a rescuer" once C confirms.

## Architecture

```mermaid
flowchart TB
    subgraph Phone["Android app (app/)"]
        UI["Compose UI<br/>Simulation, Real, Radio test"]
        RT["MeshRuntime<br/>Nearby Connections, SQLite store"]
    end
    subgraph Core["Pure Kotlin modules (core/), no Android imports"]
        P["protocol<br/>signed envelopes, payloads"]
        CR["crypto<br/>HPKE encryption via Tink"]
        L["lifesignal<br/>wellbeing and escalation rules"]
        M["mesh<br/>store-carry-forward engine"]
    end
    subgraph Server["Optional server (docker/)"]
        BE["backend<br/>Spring Boot"]
        DB[("PostgreSQL<br/>with outbox")]
        K[["Kafka"]]
        DASH["dashboard<br/>nginx"]
    end
    UI --> RT --> M & P & CR & L
    RT -->|upload when online| BE
    BE --> DB --> K --> BE
    DASH --> BE
```

| Path | Contents |
|---|---|
| `app/` | Android app (Jetpack Compose): Simulation, Real and Radio test tabs |
| `core/protocol/` | Wire formats and acceptance rules, shared by the app and the backend |
| `core/crypto/` | Payload encryption for 1 to 4 recipients (HPKE, RFC 9180, via Google Tink) |
| `core/lifesignal/` | Wellbeing and escalation rules as pure functions, plus rescuer triage |
| `core/mesh/` | Store-carry-forward engine, radio session protocol, sightings, flood limits |
| `backend/` | Optional sync server. See [backend/README.md](backend/README.md) |
| `docker/` | Docker Compose stack: PostgreSQL, Kafka, backend and dashboard |
| `scripts/` | `up` scripts for the stack, guardrail checks and QA helpers |
| `.kiro/` | Kiro specs, steering rules, hooks and a custom safety-review agent |
| `docs/` | Planning and analysis notes (mostly in Spanish) and the pitch deck |

**Server event flow.** A phone uploads an SOS. The backend stores it and an outbox event in one PostgreSQL transaction. A relay publishes the event to the Kafka topic `afterlight.envelopes.accepted`, and a consumer notifies the person's contacts once. If Kafka is down, events wait in PostgreSQL. Records that cannot be processed go to `afterlight.envelopes.accepted.DLT`.

**Privacy.** The dashboard shows routing metadata only. It cannot show names, positions or readings, because they are encrypted for the paired rescuer. Contact phone numbers stay on the phone unless the user chooses to register them with the server, where they are stored encrypted.

## Status

Last verified on **2026-12-03**, on branch `docs/kiro-evidence`:

| Check | Command | Result |
|---|---|---|
| Unit and property-based tests | `./gradlew test` | 169 pass (app 50, protocol 36, mesh 25, backend 25, lifesignal 24, crypto 9) |
| Integration tests against real PostgreSQL and Kafka | `./gradlew :backend:integrationTest` (needs Docker) | 35 pass |
| End-to-end check of the running stack | `./gradlew :backend:liveTest` (needs the stack up) | Pass |
| Android lint | `./gradlew :app:lintDebug` | 0 errors |
| Instrumented UI tests | `./gradlew :app:connectedDebugAndroidTest --no-configuration-cache` | Needs an emulator or phone |

| Part | State |
|---|---|
| Protocol, encryption, wellbeing rules, mesh engine | Done and tested |
| Server: registration by signing key, encrypted contacts, one notification per SOS, Kafka outbox, dashboard | Done and tested against real PostgreSQL and Kafka |
| Simulation mode: the full metro scenario and the watch path | Done and tested |
| Real mode: SOS button, persistence, device keys, Nearby mesh, sightings, last known position, upload, dialer, SMS and call to family, QR pairing, family check-ins, Health Connect watch monitoring | Builds and runs on the emulator. **Radio tests between real phones are pending.** |
| Release build with R8 shrinking | Configured, off by default. Turn it on with `-Pafterlight.minify` |

## Limitations

- **The three-phone run without Internet is still pending.** The mesh path has been exercised in the simulation and in JVM tests, not yet between real phones.
- **Emulators have no Bluetooth radios.** On an emulator, the Radio test tab reports `START FAILED … ApiException`, and that is expected. Use the Simulation tab there.
- **No SMS or push provider on the server.** Notifications are written to the server log. Nobody is contacted until a provider account is added.
- **No position is exact underground.** The rescuer gets an area and a time, which narrows the search without replacing it.
- **Not built yet:** the Bluetooth signal finder for the last metres, an AI rephrasing of the triage summary, and measurements under Android battery saving (Doze).
- **Google Play.** Background location is restricted on Google Play, so the demo installs the APK directly.

## FAQ

<details>
<summary><b>Does it really work with no Internet at all?</b></summary>

Yes, for the core path. Phones talk directly over Bluetooth and Wi-Fi Direct through Google Nearby Connections. The server is optional and only adds contact notifications and the dashboard when some phone finds Internet.
</details>

<details>
<summary><b>Can a stranger's phone read my SOS?</b></summary>

No. A relay stores and forwards an encrypted envelope it cannot open. Only the paired rescuer's key can decrypt the content. The signature lets the rescuer detect any change.
</details>

<details>
<summary><b>Does the app call 911 or 112 automatically?</b></summary>

No. Android does not allow it, and the project rules forbid it. The app opens the dialer with the right number and a person places the call.
</details>

<details>
<summary><b>Can a watch send an SOS on its own?</b></summary>

Only when two conditions hold together: an out-of-range reading **and** no answer to "Are you OK?" before the countdown ends. A missing reading never triggers an SOS. A simulated test reading never texts or calls anyone.
</details>

<details>
<summary><b>What happens if no rescuer is paired?</b></summary>

The SOS still travels and the person's contacts can still be texted, but no rescuer can read its details. The Real tab shows a red warning until a rescuer is paired.
</details>

<details>
<summary><b>Do I need the server to try the demo?</b></summary>

No. The Simulation tab runs the whole flow on one phone without the server or any network.
</details>

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `Docker is not running` from `up` | Start Docker Desktop, wait until it is ready, and run `up` again. |
| The `backend` container keeps restarting and its log says `password authentication failed for user "afterlight"` | `docker/.env` was recreated while an older database volume from a previous run still exists. Either restore the old `docker/.env`, or delete the old server data with `docker compose -f docker/compose.yaml down -v` and run `up` again. Warning: `down -v` erases everything stored on the server. |
| Gradle says it cannot find a Java 21 toolchain | Point `JAVA_HOME` to a JDK 21. Android Studio's bundled JDK works: `C:\Program Files\Android\Android Studio\jbr` on Windows. |
| `SDK location not found` | Set `ANDROID_HOME`, or create `local.properties` with `sdk.dir=<path to your Android SDK>`. Android Studio does this for you. |
| Radio test shows `START FAILED … ApiException` | You are on an emulator, or Bluetooth, location or nearby-device permissions are off. Use real phones and allow the permissions. |
| The app cannot reach the server from the emulator | Use `http://10.0.2.2:8180`, not `127.0.0.1`, and use the debug build. |
| The dashboard says "Wrong token" | Copy `DASHBOARD_TOKEN` from `docker/.env` without spaces. |

## Locating a person without Internet

GPS works without Internet, but not underground or under rubble. AFTERLIGHT therefore never relies on one position. It combines several location clues, and each clue carries its source and the time it was measured. The rescuer always sees "was near X at time T, according to Y", never "is at X".

| Source | Built | Works where | Signed by |
|---|---|---|---|
| Current GPS fix | Yes | Outdoors | The person |
| Last known GPS fix, with its age | Yes | Anywhere a fix was taken before | The person |
| Fixed node sighting ("received at Platform 2 at 10:43") | Yes | Stations and buildings with an installed relay | The fixed node |
| Passenger phone sighting (opt-in, coarse) | Yes | Wherever that phone has a fix | The receiving phone |
| Bluetooth signal finder for the last metres | **Not yet** | Rubble, carriages | Not transmitted |

A sighting is a separate signed message that references the SOS. The SOS itself is never modified, so its signature stays valid. A passenger phone signs sightings only after its owner consents, and it rounds its position so the passenger's own location is not exposed.

## Built with Kiro

The project was planned and built with [Kiro](https://kiro.dev). The evidence lives in [`.kiro/`](.kiro):

- **Specs:** requirements, design and task lists for `lifesignal-engine`, `location`, `mesh-network`, `security-privacy` and `sos-management`.
- **Steering:** project rules for clinical safety, privacy, accessibility, testing, structure and product.
- **Hooks:** saving core code runs the JVM tests of the four core modules, saving app or core code runs the privacy and clinical-safety guardrail checks, and every finished spec task runs the whole unit test suite.
- **Agent:** a custom `safety-reviewer` agent reviews changes against the clinical-safety rules.

## Third-party software

Built on standard open-source libraries: Kotlin, Jetpack Compose, Google Nearby Connections, Health Connect, Google Tink, ZXing, ML Kit code scanner, Spring Boot, PostgreSQL, Apache Kafka, Flyway, Kotest and Testcontainers. No code from projects started before the hackathon submission period is included.

## License

[Apache License 2.0](LICENSE)
