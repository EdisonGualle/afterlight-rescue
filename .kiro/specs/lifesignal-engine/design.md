# Design: lifesignal-engine

> **Written after the code (retro-spec), 2026-12-02.** `requirements.md` was written first, on 2026-11-23. The code was then built in chat-driven sessions and team commits, not by executing this task list. This document was reconstructed from the code and tests to record the as-built design, map it to the requirements and list the remaining work as open tasks.

## Overview

The wellbeing rules are one pure Kotlin function, `LifeSignalEngine.evaluate`, in `core/lifesignal`. It takes the person's last answer, the time "Are you OK?" was asked, the incident time, heart-rate, step and shaking samples, and the current time. It returns a status, the next action, a ranking level and a list of findings, each with its measurement time and age when a datum exists. It reads no clock, sensor or storage.

The app uses the engine in two places:
- Real mode: `WellbeingController` and `MeshRuntime` evaluate heart-rate samples read from Health Connect. A fresh out-of-range reading asks "Are you OK?" in a notification and in the `WatchPanel`. An SOS with trigger `AUTOMATIC_NO_RESPONSE` is created only when the countdown ends with no answer and the latest reading is still fresh and out of range.
- Simulation: `MeshSimulation` feeds a simulated watch reading to the same engine.

Family check-ins, an "Are you OK?" sent by a paired person over the mesh, are a separate path that does not use the engine. As built, real mode feeds only heart rate to the engine, and no screen shows the engine's findings. Nothing has been tested with a real watch or on real phones. The evidence is JVM tests and instrumented tests on an Android emulator.

## Architecture (as built)

| Part | Path (app paths under `app/src/main/kotlin/app/afterlight/rescue/`) | Contents |
|---|---|---|
| Rules, pure JVM (Java 17) | `core/lifesignal/src/main/kotlin/app/afterlight/lifesignal/` | `LifeSignalEngine.kt`, `RescuerTriage.kt` |
| Wire format, pure JVM | `core/protocol/src/main/kotlin/app/afterlight/protocol/Payload.kt` | `SosTrigger`, `Evidence`, check-in payloads, `PayloadCodec` |
| Mesh, pure JVM | `core/mesh/src/main/kotlin/app/afterlight/mesh/EnvelopeFactory.kt` | `checkinRequest` (6 h TTL), `checkinResponse` |
| App loop | `wellbeing/WellbeingController.kt`, `mesh/MeshRuntime.kt` | Watch loop, answers, check-ins, SOS creation |
| Android inputs | `health/HealthReader.kt`, `sensors/Sensors.kt` | Health Connect, `ShakeMonitor` |
| Android outputs | `notify/Receivers.kt`, `notify/LocalAlerts.kt`, `ui/RealModeScreen.kt` | `WellbeingNotifier`, `WellbeingAnswerReceiver`, `WatchPanel`, `IncomingCheckins`, `PeoplePanel`, `InboxCard` |
| Demo | `simulation/MeshSimulation.kt`, `SimulationViewModel.kt`, `SimulationScreen.kt` | One-phone watch path (`WearableCard`) |

`core/lifesignal` depends only on `:core:protocol`. There is no `feature/lifesignal`, `core/health` or Wear OS module: `settings.gradle.kts` includes `:core:protocol`, `:core:mesh`, `:core:crypto`, `:core:lifesignal`, `:backend` and `:app`.

```mermaid
flowchart LR
  HC[Health Connect] --> HR[HealthReader.heartRateSince]
  HR --> TICK[MeshRuntime.wellbeingTick]
  TICK --> WC[WellbeingController.evaluate]
  WC --> ENG[LifeSignalEngine.evaluate]
  WC -->|WellbeingEffect| TICK
  TICK -->|ShowQuestion, UpdateCountdown| WN[WellbeingNotifier.showQuestion]
  TICK -->|CreateSos| SOS[MeshRuntime.createSos]
  SHAKE[ShakeMonitor.lastShaking] --> SOS
  ANS[WatchPanel, WellbeingAnswerReceiver] --> ANSW[MeshRuntime.answerWellbeing]
  ANSW -->|I need help| SOS
  SIM[MeshSimulation] --> ENG
```

`wellbeingTick` runs every 15 s (`TICK_MILLIS`) while the relay runs. It also runs when monitoring is switched, after an answer, after the debug test reading, and once at the countdown deadline (`scheduleWellbeingDeadline`, countdown plus 1 s). Each run reads the heart-rate samples of the last 30 minutes (`SAMPLE_WINDOW_MILLIS`).

## Components and interfaces

### `LifeSignalEngine.evaluate(input: WellbeingInput, settings: WellbeingSettings, nowMillis: Long): Assessment`

- It uses the latest heart-rate sample measured at or before `nowMillis`. The sample is fresh if measured within `freshnessMillis`, and out of range if below `lowBpm` or above `highBpm`.
- An answer counts only if it was given at or after the later of `questionAskedAtMillis` and `incidentAtMillis`.
- "I'm OK" holds for `postponeMillis`. A fresh out-of-range reading measured after that reopens the question.

| Effective answer | Status | Action |
|---|---|---|
| `NEED_HELP` | `HELP_REQUESTED` | `SendSos(MANUAL)`, or `None` if `sosAlreadySent` |
| `OK` | `CONFIRMED_BY_USER` | `None` |
| `LATER` | `POSTPONED` | `AskAreYouOk` after `postponeMillis` if still out of range and no SOS exists, else `None` |
| none; no fresh out-of-range reading, or an SOS exists | `UNCONFIRMED` | `None` |
| none; out of range; no question yet | `UNCONFIRMED` | `AskAreYouOk` |
| none; out of range; question asked | `UNCONFIRMED` | `Countdown(remainingMillis)`, then `SendSos(AUTOMATIC_NO_RESPONSE)` |

- Findings: `NO_HEART_RATE_DATA`, `NO_RECENT_HEART_RATE`, `HEART_RATE_OUT_OF_RANGE` or `HEART_RATE_IN_RANGE`; `LATE_SYNC` when a sample arrived more than `lateSyncMillis` after it was measured; `ACTIVITY_AFTER_INCIDENT` for the latest step sample that starts at or after the incident and has a count above 0; `STRONG_SHAKING` within `shakingWindowMillis`; `USER_ANSWER`; `NO_ANSWER_YET`. They are sorted newest first.
- `risk` is `HIGH` after "I need help" or for a fresh out-of-range reading without "I'm OK", `LOW` after "I'm OK", `MEDIUM` when an incident time is set, otherwise `LOW`. The app does not read it.

### `WellbeingController` (`wellbeing/WellbeingController.kt`)

- `evaluate(memory, samples, sosActive, canAsk, nowMillis): WellbeingStep` turns the engine action into a `WellbeingEffect`. `AskAreYouOk` gives `ShowQuestion` and stores the question time. `Countdown` gives `UpdateCountdown(secondsLeft)`. `SendSos` gives `CreateSos(trigger, evidence)` with the latest reading as `Evidence.HeartRate`.
- With `canAsk = false` it returns `CannotAsk` (or `None`) and clears `questionAskedAtMillis`, so a later tick never counts down from a question the person did not see.
- `answer(memory, answer, samples, nowMillis)` stores the answer with its time; "I need help" returns `CreateSos(MANUAL)` at once. `questionOpen(memory, sosActive)` is true while a question is asked, unanswered and no SOS exists.

### `MeshRuntime` (`mesh/MeshRuntime.kt`)

Public: `setWatchMonitoring`, `answerWellbeing`, `writeTestReading` (writes only in debug builds), `askPerson`, `answerCheckin`. Private: `wellbeingTick`, `scheduleWellbeingDeadline`, `createSos`. `createSos` does nothing while the person's own SOS is active, adds the latest shaking of the last 60 minutes as `Evidence.Shaking`, and starts the SMS and call escalation of the sos-management spec. The UI reads `MeshUiState.wellbeing` (`WellbeingUi`), `people` and `incomingCheckins`.

### Android edges

- `HealthReader` (`health/HealthReader.kt`): `status()`, `hasReadPermissions()`, `heartRateSince(since)`, `stepsSince(since)` (never called), `canWriteTestData()`, `writeTestHeartRate(bpm, at)` (debug builds). The source is `dataOrigin.packageName`; the arrival time is `metadata.lastModifiedTime`.
- `ShakeMonitor` (`sensors/Sensors.kt`): an accelerometer magnitude of at least 1,800 milli-g for 2 s sets `lastShaking` (time and peak). It runs with the relay and keeps only the latest event, in memory.
- `WellbeingNotifier` (`notify/Receivers.kt`): `showQuestion(context, secondsLeft)` posts an ongoing notification on channel `wellbeing_question` (`IMPORTANCE_HIGH`, vibration on, alarm category, no custom sound) with "I'm OK" and "I need help" actions. `canAsk(context)` is true only when notifications are allowed and the channel is not blocked. `showCheckin` announces a family check-in. `WellbeingAnswerReceiver` (not exported) passes a notification answer to `MeshRuntime.answerWellbeing`.

### UI (`ui/RealModeScreen.kt`, `simulation/SimulationScreen.kt`)

- `WatchPanel`: a switch, off by default (`AppSettings.watchMonitoring`), that turns on only if `WellbeingNotifier.canAsk`; Health Connect status and the permission button; the latest reading, "Heart rate N bpm, measured M min ago (source)", or "No recent heart-rate data. Missing data is never an alarm."; while a question is open, "Are you OK?", "Automatic SOS in N s if there is no answer", "I'm OK" and "I need help"; in debug builds, a button that writes a 42 bpm test reading.
- `IncomingCheckins` offers "I'm OK", "I need help" and "Later" for a family check-in. `PeoplePanel` shows the asker "Not asked yet.", "Asked at <time>. No answer yet: wellbeing unconfirmed." or "Answered ... at <time>.".
- `Inbox` and `InboxCard` show the rescuer `RescuerTriage.rank` and `assess`: every clue with its source and age, newest first, then a disclaimer. The card's emergency button calls `LocalAlerts.dialEmergency` (`notify/LocalAlerts.kt`), which only opens the dialer; a person places the call.
- `WearableCard` (simulation) shows the simulated reading, the question, the countdown and the status.

## Data models

- Engine input (`LifeSignalEngine.kt`): `Answer {OK, NEED_HELP, LATER}`, `UserAnswer(answer, atMillis)`, `HeartRateSample(bpm, measuredAtMillis, ingestedAtMillis, source)`, `StepsSample(count, startMillis, endMillis, ingestedAtMillis, source)`, `ShakingEvent(atMillis, peakMilliG)`, `WellbeingInput(incidentAtMillis, questionAskedAtMillis, lastAnswer, heartRate, steps, shaking, sosAlreadySent)`.
- `WellbeingSettings` defaults: `lowBpm` 45, `highBpm` 150, `freshnessMillis` 10 min, `countdownMillis` 120 s, `postponeMillis` 15 min, `lateSyncMillis` 30 min, `shakingWindowMillis` 60 min. The constructor rejects `lowBpm` below 20 or not below `highBpm`, `highBpm` above 250, a countdown outside 30 s to 10 min, and windows that are not positive.
- Engine output: `WellbeingStatus {CONFIRMED_BY_USER, HELP_REQUESTED, POSTPONED, UNCONFIRMED}`, `Action {None, AskAreYouOk, Countdown, SendSos}`, `RiskLevel {LOW, MEDIUM, HIGH}`, `Finding(kind, measuredAtMillis, ageMillis, detail)`, `Assessment(status, action, risk, findings)`. No status or finding kind names a health, life or death state.
- App: `WellbeingMemory(questionAskedAtMillis, answer)`, kept in SharedPreferences by `AppSettings.wellbeingMemory` (keys `wb_asked`, `wb_answer`, `wb_answered_at`); `WellbeingEffect {None, ShowQuestion, UpdateCountdown, CreateSos, CannotAsk}`; `WellbeingStep(memory, effect, assessment)`; `WellbeingUi`.
- Wire, inside the encrypted payload (`Payload.kt`): `SosTrigger {MANUAL(1), AUTOMATIC_NO_RESPONSE(2)}`; `Evidence.HeartRate(bpm, measuredAtMillis, source)`, `Evidence.Steps(count, startMillis, endMillis, source)`, `Evidence.Shaking(atMillis, peakMilliG)`; `CheckinRequestPayload(fromName, askedAtMillis, replyKey)`; `CheckinAnswer {OK(1), NEED_HELP(2), LATER(3)}`; `CheckinResponsePayload(answer, answeredAtMillis, evidence)`. Evidence carries the measurement time, not the arrival time.

## Error handling

- `HealthReader` wraps its permission check, its reads and its test write in `runCatching`. An unavailable SDK, a missing permission or an exception gives an empty list or `false`. The engine then reports `NO_HEART_RATE_DATA` and does nothing.
- Samples measured after `nowMillis` are ignored. A sample older than the freshness window gives `NO_RECENT_HEART_RATE` and never starts a countdown.
- Notifications off or the channel blocked gives `CannotAsk`. `MeshRuntime` cancels the deadline, clears the notification, logs once per episode and sends nothing. `WatchPanel` does not switch monitoring on without notifications and says why. QA found the original false alarm on 2026-12-02 (`docs/PENDIENTES_QA.md`, T2). `WellbeingNotifier.post` also re-checks `POST_NOTIFICATIONS` and catches `SecurityException`.
- `MeshRuntime` runs this work on its single mesh thread. An exception becomes a `RuntimeProblem` (`SOS_FAILED`, `CHECKIN_FAILED`, `UNEXPECTED`) and a log line with the exception class only.
- `WellbeingAnswerReceiver` ignores an unknown answer. A malformed check-in payload decodes to `null` and is skipped. Before encoding, bpm is clamped to 0–400 and the source is truncated to 32 UTF-8 bytes.
- Untested edge case: a question stays open until an answer, an SOS, switching monitoring off or notifications being turned off. If the reading returns to range, nothing is sent, but the `WatchPanel` keeps showing the question and its countdown stops at "Automatic SOS in 0 s". Once the countdown time has passed, the next fresh out-of-range reading sends the automatic SOS at once, without a new question or countdown.

## Testing strategy

JVM tests use Kotest (`FunSpec`, with `checkAll` for properties). Instrumented tests use AndroidJUnit4 and Compose UI tests. For 2026-12-02, `docs/PENDIENTES_QA.md` records `./gradlew test` 141/141 and `connectedDebugAndroidTest` 15/15 on an emulator, and notes that the watch test failed once when the machine ran out of memory and passed when run again alone. These runs were not repeated for this document.

| Test file | What it proves |
|---|---|
| `core/lifesignal/src/test/kotlin/app/afterlight/lifesignal/LifeSignalEngineTest.kt` | 13 examples: ask, countdown, automatic SOS, "I'm OK", "I need help" once, "Later", re-ask after "I'm OK", no re-ask shortly after it, old data, activity, late sync, shaking, countdown bounds. 7 properties, listed below |
| `core/lifesignal/src/test/kotlin/app/afterlight/lifesignal/RescuerTriageTest.kt` | Ranking and clue order; properties: no forbidden word in any summary or reason, the disclaimer is last, an acknowledged case is `LOW` |
| `app/src/test/kotlin/app/afterlight/rescue/RealModeLogicTest.kt` | `WellbeingController`: asks once, counts down, sends the automatic SOS with the reading; "I'm OK" closes; "I need help" at once; no or old data never asks; an SOS stops the escalation; property: with `canAsk = false`, no SOS, no question and no stored question time |
| `app/src/test/kotlin/app/afterlight/rescue/simulation/MeshSimulationTest.kt` | Simulated watch path: the automatic SOS reaches the rescuer with trigger and reading; "I'm OK" sends nothing; "I need help" sends at once |
| `core/mesh/src/test/kotlin/app/afterlight/mesh/CheckinAndHopsTest.kt` | A check-in and its answer cross a relay; only the asker can open the answer |
| `core/protocol/src/test/kotlin/app/afterlight/protocol/PayloadCodecTest.kt` | Check-in and SOS payloads, including trigger and evidence, round-trip; truncation is rejected |
| `app/src/androidTest/kotlin/app/afterlight/rescue/HealthAndQrTest.kt` | `aReadingWrittenToHealthConnectIsReadBackWithItsMeasurementTime` |
| `app/src/androidTest/kotlin/app/afterlight/rescue/AppFlowTest.kt` | `watchPathAsksFirstAndNeedHelpCreatesTheSos`: test reading, in-app question, "I need help", SOS saved |

Both instrumented tests skip themselves (`assumeTrue`) without Health Connect or in a non-debug build. `scripts/check-guardrails.ps1`, run on save by `.kiro/hooks/guardrails-on-save.json`, applies its "Forbidden health claim in text" rule to `.kt` and `.xml` files under `app` and `core`. The on-save JVM hook, `.kiro/hooks/jvm-tests-on-core-change.json`, does not match `core/lifesignal` and does not run `:core:lifesignal:test`.

Not verified: any real watch or real phone; whether the notification reaches a watch, vibrates or makes a sound; the loop with the screen off, in Doze, after the process is killed (`RelayService` returns `START_NOT_STICKY`) or after a reboot; battery use; the sync delays of real watch apps; the `ShakeMonitor` threshold; the notification answer buttons; Health Connect unavailable or permission denied; `answerCheckin` creating an SOS; `WellbeingMemory` across restarts; a countdown that runs out inside `MeshRuntime` (no test waits for the deadline).

### Candidate correctness properties

| Candidate property in `requirements.md` | Existing property in `LifeSignalEngineTest` | Not covered |
|---|---|---|
| Never "confirmed" unless the user answered "I'm OK" | `property: status is CONFIRMED_BY_USER only after an "I'm OK" answer` | Family check-ins, which bypass the engine |
| Ingestion time never changes whether activity counts as post-incident | `property: ingestion time never changes the status, the action or the risk` | The `ACTIVITY_AFTER_INCIDENT` finding itself is not compared |
| No SOS for any inactivity duration without an explicit request | `property: without heart-rate data no countdown or automatic SOS ever happens`; `property: an automatic SOS needs a fresh out-of-range reading, an asked question and an ended countdown` | No property that `SendSos(MANUAL)` follows only "I need help" |

Other existing properties: every age is now minus the measurement time; no finding text uses a forbidden health, life or death word or "earthquake"; "I need help" for the current question always gives `HIGH` and a manual SOS unless one exists; the notifications-off property in `RealModeLogicTest`; the two `RescuerTriageTest` properties.

## Requirement coverage

Full test paths are in the table under Testing strategy. Totals: 10 Done, tested; 1 Done, code only; 12 Partial; 0 Not done; 2 Needs real phones (25 rows).

| ID | Status | Evidence |
|---|---|---|
| R1.1 | Done, tested | `LifeSignalEngineTest.kt`: `"I'm OK" stops the escalation`; `RealModeLogicTest.kt`: `wellbeing: "I'm OK" closes the question and nothing is sent`. The answer time is kept in `WellbeingMemory`. A check-in answer with its time: `CheckinAndHopsTest.kt` |
| R1.2 | Done, tested | `RealModeLogicTest.kt`: `wellbeing: "I need help" creates a manual SOS at once`; `MeshSimulationTest.kt`: `watch path: "I need help" sends a manual SOS at once`; `AppFlowTest.kt`: `watchPathAsksFirstAndNeedHelpCreatesTheSos`. The check-in path (`MeshRuntime.answerCheckin`) is code only |
| R1.3 | Partial | Engine: `LifeSignalEngineTest.kt`: `"Later" postpones, then asks again if the reading is still out of range`. The watch path offers no "Later" (`WatchPanel`, notification, `WearableCard`). A family check-in "Later" reaches the asker, and nothing is rescheduled (code only) |
| R1.4 | Partial | Engine: `UNCONFIRMED` without an answer (`LifeSignalEngineTest.kt`: `activity after the incident is evidence only; status stays unconfirmed`). The asker sees "No answer yet: wellbeing unconfirmed." (`PeoplePanel`, code only). No reminder to a contact. Once the 6 h TTL passes, `MeshNode.purgeExpired` (run on each relay tick) deletes the request and the card falls back to "Not asked yet." |
| R2.1 | Partial | Engine: `LifeSignalEngineTest.kt`: `activity after the incident is evidence only; status stays unconfirmed` (source in the text, time in `measuredAtMillis`). The app never reads steps or sets `incidentAtMillis`, and no screen shows findings |
| R2.2 | Partial | The same test asserts `UNCONFIRMED` and "Activity detected: 200 steps (phone); wellbeing still unconfirmed". Not displayed in the app |
| R2.3 | Done, tested | `LifeSignalEngineTest.kt`: `property: ingestion time never changes the status, the action or the risk`; the step filter uses `startMillis` and `endMillis` only. Engine only (see R4.1) |
| R2.4 | Partial | `LifeSignalEngineTest.kt`: `a sample that arrived long after it was measured is labelled late sync` (heart rate). Late sync for steps is code only. Not displayed. `Evidence` has no arrival time, so a rescuer cannot see it |
| R3.1 | Partial | Heart rate only: `NO_RECENT_HEART_RATE`, "No heart-rate data since this time" (`LifeSignalEngineTest.kt`: `old data is "no data since", not an alarm, and never starts a countdown`). No finding for missing steps. `WatchPanel` shows "No recent heart-rate data. Missing data is never an alarm." without a time. No status or finding kind expresses immobility |
| R3.2 | Partial | No "no steps for 60 minutes" message exists. Steps never change the action: `LifeSignalEngineTest.kt`: `property: without heart-rate data no countdown or automatic SOS ever happens` and the automatic-SOS property |
| R4.1 | Partial | `HealthReader.stepsSince` maps `dataOrigin`, start, end and `lastModifiedTime`, but nothing calls it, and no test covers it. Heart rate is read the same way: `HealthAndQrTest.kt`: `aReadingWrittenToHealthConnectIsReadBackWithItsMeasurementTime` |
| R4.2 | Done, code only | `HealthReader` returns empty results; `WatchPanel` shows "Health Connect is not available on this phone. The app works without watch data." Empty data does nothing: `RealModeLogicTest.kt`: `wellbeing: no data or old data never asks, and an existing SOS stops the escalation`. The Android path has no test |
| R4.3 | Partial | Simulation: "SIMULATION" badge and banner (`SimulationScreen.kt`), watch source "Watch (simulated)" (`MeshSimulation.WATCH_SOURCE`), platform label checked by `AppFlowTest.kt`: `simulationShowsTheMetroScenarioToTheRescuer`. The real-mode debug test reading shows the app's package name as its source, not "simulated" |
| R5.1 | Done, tested | `LifeSignalEngineTest.kt`: `property: no finding text makes a health, life or death claim`; `RescuerTriageTest.kt`: `property: no summary or reason ever makes a health, life or death claim`; `scripts/check-guardrails.ps1` on save |
| R5.2 | Done, tested | `LifeSignalEngine.evaluate` returns the status, the findings and their ages (signature differs, see Deviations); `LifeSignalEngineTest.kt`: `property: every age is now minus the measurement time` |
| R5.3 | Done, tested | No AI summary exists. The rule-based `RescuerTriage` summary lists evidence only: `RescuerTriageTest.kt`: `property: no summary or reason ever makes a health, life or death claim` |
| R6.1 (phone) | Partial | `LifeSignalEngineTest.kt`: `low heart rate with no question yet asks "Are you OK?"`; `RealModeLogicTest.kt`: `wellbeing: low reading asks once, counts down, then sends an automatic SOS with the reading`; `AppFlowTest.kt`: `watchPathAsksFirstAndNeedHelpCreatesTheSos` (in-app question). The thresholds are fixed at 45 and 150 bpm, not set by the user |
| R6.1 (watch, vibration, sound) | Needs real phones | No watch-side code. `WellbeingNotifier.showQuestion` uses an `IMPORTANCE_HIGH` channel with vibration; no test and no device has checked it |
| R6.2 | Done, tested | `LifeSignalEngineTest.kt`: `"I'm OK" stops the escalation`; `RealModeLogicTest.kt`: `wellbeing: "I'm OK" closes the question and nothing is sent`; `MeshSimulationTest.kt`: `watch path: "I'm OK" stops the escalation and no SOS is sent` |
| R6.3 | Done, tested | `RealModeLogicTest.kt`: `wellbeing: "I need help" creates a manual SOS at once`; `MeshSimulationTest.kt`; `AppFlowTest.kt`: `watchPathAsksFirstAndNeedHelpCreatesTheSos` |
| R6.4 | Done, tested | `LifeSignalEngineTest.kt`: `no answer when the countdown ends sends an automatic SOS` and the automatic-SOS property; `RealModeLogicTest.kt` (trigger and bpm); `MeshSimulationTest.kt`: `watch path: low reading asks first; no answer sends an automatic SOS with the reading as evidence`. Source and time travel in `Evidence.HeartRate`, but no test asserts them. JVM only |
| R6.5 | Partial | No countdown on old data: `LifeSignalEngineTest.kt`: `old data is "no data since", not an alarm, and never starts a countdown`; `RealModeLogicTest.kt`. `WatchPanel` shows the last reading's age or "No recent heart-rate data", not "no data since <time>" |
| R6.6 | Partial | Default 120 s and bounds of 30 s to 10 min: `LifeSignalEngineTest.kt`: `settings reject a countdown outside safe bounds`. The user cannot change it: `MeshRuntime` and `WatchPanel` use `WellbeingSettings()` |
| R7.1 | Needs real phones | `ShakeMonitor`: code only, no automated test. The latest event is kept in memory and added to an SOS as `Evidence.Shaking` |
| R7.2 | Done, tested | `LifeSignalEngineTest.kt`: `shaking is context only`; "earthquake" is in both forbidden-word lists; the rescuer line ends with "(context only)" (`RescuerTriage`) |

## Deviations from the requirements

- **Signature (R5.2).** The function is `evaluate(input: WellbeingInput, settings: WellbeingSettings, nowMillis: Long): Assessment`, not `evaluate(checkin, samples, now)`, and the result also holds an `Action` and a `RiskLevel`. The `WellbeingInput` KDoc says the caller owns the state, and `core/lifesignal/build.gradle.kts` says the module has "No Android, no I/O, no clock".
- **Heart rate only in real mode.** Steps are not read, although `READ_STEPS` is declared and requested, the permission button says "Allow reading heart rate and steps", and `privacy_text` in `strings.xml` says the app reads steps. `incidentAtMillis` is never set. Shaking skips the engine and goes straight into the SOS evidence.
- **Findings are not displayed.** No screen renders `Assessment.findings`, including the person's own answer and its time. The rescuer sees `RescuerTriage` text built from the SOS evidence.
- **Two "Are you OK?" paths.** Family check-ins use `CheckinAnswer` over the mesh and do not pass through the engine. `PeoplePanel` builds the asker's text from the presence of an answer.
- **"Later"** exists in the engine and for family check-ins, but not on the watch path.
- **Re-asking.** "I'm OK" holds for `postponeMillis` (15 min); a fresh out-of-range reading measured later asks again. An answer counts only for the current question or incident. Both rules are stated in comments in `LifeSignalEngine.evaluate`.
- **Fixed values.** 45 bpm, 150 bpm and 120 s apply to everyone. `docs/PENDIENTES_QA.md` lists per-person values as later work.
- **Added rule.** No question and no automatic SOS when the question cannot be shown (`CannotAsk`). The `WellbeingController` KDoc says silence then proves nothing.
- **Health Connect scope.** `.kiro/steering/tech.md` says "steps only, read-only". The app reads heart rate, which R6 needs, and debug builds declare `WRITE_HEART_RATE` in `app/src/debug/AndroidManifest.xml` "so the watch path can be demonstrated and tested without a watch" (comment in that file).
- **No watch-side code and no demo setting.** The question is a phone notification plus the `WatchPanel`. Demo mode is the Simulation tab.
- **R5.3.** `RescuerTriage` is rule-based "on purpose: predictable, offline and auditable" (its KDoc). No AI summary exists.
