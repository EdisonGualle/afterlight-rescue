# Transport spike: test protocol and results

Goal: prove that two Android phones exchange signed envelopes over Nearby Connections with **no Internet**, and measure what happens with the screen locked. This is the project's biggest technical risk. Record real results only; do not fill a cell from memory or from emulator runs.

## Devices

| Label | Brand / model | Android version | Google Play Services version | Battery saver default |
|---|---|---|---|---|
| A | | | | |
| B | | | | |

## Setup (once per phone)

1. Settings → About phone → tap Build number 7 times. Then Developer options → enable **USB debugging**.
2. Connect by USB and accept the prompt. In a new terminal: `adb devices` must list the phone.
3. From the repository root: `.\gradlew.bat :app:installDebug` (installs on every connected phone).
4. Open **AFTERLIGHT**, tap **Grant permissions**, allow everything requested.

## Offline condition (every test)

1. Turn on **airplane mode**.
2. Turn **Bluetooth** back on and **Wi-Fi** back on (without joining any network). Location services on.
3. Confirm no Internet: open a browser, a page must not load.

## How the app measures

- **Start node** runs a foreground service with a notification. While running, it sends a new signed test envelope to every connected phone every 15 seconds.
- Counters on screen: Sent, Received, Valid, Rejected.
- Every event is also written to `files/spike-events.csv` on the phone. Copy it with:
  `adb -s <serial> exec-out run-as app.afterlight.rescue cat files/spike-events.csv > spike-A.csv`
- `adb devices` lists the serial numbers.

## Test cases

Distance about 1 m unless stated. Leave each case running **5 minutes** (about 20 messages per direction).

| # | Condition | Expected | A: sent / valid on B | B: sent / valid on A | Rejected | Time to first CONNECTED (s) | Notes |
|---|---|---|---|---|---|---|---|
| 1 | Both screens on, app open | Connect, every message valid | | | | | |
| 2 | Both screens locked | Messages keep flowing | | | | | |
| 3 | App in background (home button) on both | Messages keep flowing | | | | | |
| 4 | App removed from recents on A | Note what happens | | | | | |
| 5 | Battery saver on, screens locked | Note what happens | | | | | |
| 6 | Stop node on B for 1 min, then start again | Reconnects without action on A | | | | | |
| 7 | Walk B away until messages stop, then come back | Note max distance and reconnection | | | | | |
| 8 | Same as 2 for 30 minutes | Note battery % used on each phone | | | | | |

Distance test (case 7): record the distance where messages stop, indoors and outdoors.

| Environment | Max distance with messages (m) | Notes (walls, obstacles) |
|---|---|---|
| Indoors | | |
| Outdoors | | |

## Decision after the spike

| Result | Decision |
|---|---|
| Cases 1–3 pass | Continue with the mesh engine (inventory sync, persistence) |
| Case 1 passes, 2 or 3 fail | Use plan B: foreground-only exchange with a visible "Sync now" action; document it honestly |
| Case 1 fails | Stop and investigate (permissions, Play Services version, radios) before writing more code |

Record the decision and date here:

- Decision:
- Date:
