# WIP safety fixes before merging docs/kiro-evidence

- Feature: `wip-safety-fixes`
- Branch: `docs/kiro-evidence` (local, tracks origin). Work starts at `325bc9f`.
- Engram mirror: `odd/wip-safety-fixes/tasks` (project `afterlight-rescue`)
- Created: 2026-12-02

## Objective

Fix the three problems found in the review of WIP commit `325bc9f`, each with tests, and verify the branch with `./gradlew test` and lint so the team can merge it into `main`.

## Problem

`325bc9f` ("wip(app): fixes from the safety review, plus lifesignal tasks") was committed without re-running the tests. The review (safety-reviewer agent plus parent spot checks in the code) found:

1. The wellbeing episode is closed before the SOS exists. If `createSos` fails, nothing retries (`WellbeingController.kt:105`, `:114`; `MeshRuntime.kt:343-347`, `:375-393`, `:552-553`).
2. The debug test reading can end in an automatic SOS that texts and calls real family contacts without saying it is a test (`MeshRuntime.kt:352`, `:438-470`).
3. Three texts claim more than the state proves: `real_uploaded_at`, `setup_server_hint` and `esc_sms_sent` (`strings.xml:129`, `:191`, `:223`; `MeshRuntime.kt:428-429`, `:673`, `:687`).

## Why

Clinical-safety and honesty rules (`.kiro/steering/clinical-safety.md`, `.kiro/steering/product.md`): an explicit "I need help" must create an SOS, simulated data must be labelled, and the app never claims more than the state proves. Submission deadline: 4-Dec-2026 14:00 PT.

## Scope

- In: the three fixes, their JVM tests, `test` and `:app:lintDebug`, one work-unit commit per task on `docs/kiro-evidence`.
- Out: push and merge into `main` (the user decides), per-contact SMS tracking and retries, relay consent, the other review findings (see Follow-ups), instrumented tests (no emulator in this step).

## Constraints

- `core/*` stays pure Kotlin/JVM. Compose screens do not touch storage or Nearby directly.
- Conventional Commits in the team's style, no AI attribution. Do not rewrite `325bc9f` or earlier history.
- Keep each change to the smallest code that meets its acceptance criteria.

## Settings

- TDD: off. Source: no project or session setting enables it; `.kiro/steering/testing.md` requires tests, not test-first. Tests are still written with each fix.
- Test runner: `.\scripts\qa\run-gradle.ps1 -Name <name> -TaskLine "<tasks>"`. It sets JDK 21 and `ANDROID_HOME` and logs to `%TEMP%\afterlight-<name>.log`.
- Receipt-driven review: on (global). Assessment after each work-unit commit. First boundary: `325bc9f`. Last reviewed boundary: `f02133c`. The review record lives in `.git/gentle-ai` of the clone that ran the review, so `git push` does not carry it.
- Delivery: forecast about 250 authored changed lines. The three fix commits came to 468, tests included (the review assessment's count). That is above the 400-line budget. Strategy: ask-on-risk. Before a pull request into `main`, choose chained PRs (`stacked-to-main` or `feature-branch-chain`) or a maintainer-approved `size:exception`. Push and PR stay with the user.

## Tasks

- [x] **T1. Retry a failed SOS instead of closing the episode.** Commit `c59d464`.
  - Route: delegated writer (writer trigger: `WellbeingController.kt`, `MeshRuntime.kt` and tests).
  - Acceptance:
    - A failed SOS after "I need help" is retried with the MANUAL trigger on the next wellbeing tick, until an SOS exists. It is never dropped silently.
    - A failed automatic SOS is retried on the next tick without a new question or countdown.
    - Once an SOS exists, the same question, answer or reading never sends a second one (existing tests stay green).
    - A second explicit "I need help" after a handled episode still creates an SOS when none is active.
  - Checks: targeted JVM tests, then `test`.
- [x] **T2. No SMS or call for an automatic SOS caused only by the app's own simulated test reading.** Commit `b79c97d`.
  - Route: delegated writer (`MeshRuntime.kt`, `Escalation.kt`, `AppSettings.kt`, strings, tests).
  - Acceptance:
    - An automatic SOS whose out-of-range readings all come from the app's simulated test reading sends no family SMS and places no call.
    - That SOS still travels the mesh with its SIMULATED evidence. The escalation status and the event log say that contacts were not texted or called because it was a test reading.
    - A real or mixed reading still escalates as before. A manual SOS still texts.
  - Checks: JVM tests for the escalation planner and for the simulated-trigger detection.
- [x] **T3. Honest texts.** Commit `f02133c`.
  - Route: delegated writer (`MeshRuntime.kt`, `RealModeScreen.kt`, `strings.xml`, tests).
  - Acceptance:
    - "Reached the server at <time>" appears only after the server answered for the person's own SOS id, with that time.
    - `setup_server_hint` says that each phone uploads only to the server set on that phone, and only when it has one and finds Internet.
    - `esc_sms_sent` says only what is proven: the network confirmed sending at least one SMS. Delivery is not confirmed.
    - The code comments near `MeshRuntime.kt:535` and `:667-668` no longer say that contacts are notified.
  - Checks: JVM tests for the upload helper and for the shipped texts.
- [x] **Close.** `test` and `:app:lintDebug` pass on the final commit `f02133c`.

## Progress and evidence

- Baseline on `325bc9f` (2026-12-02 21:22): `run-gradle.ps1 -Name baseline -TaskLine "test :app:lintDebug"` gave BUILD SUCCESSFUL in 2m 49s, EXIT=0.
  - Unit tests, all passing: app 35, core:mesh 25, backend 25, core:protocol 36, core:crypto 9, core:lifesignal 24 (154 in total).
  - The protocol, crypto and lifesignal suites were UP-TO-DATE, so their inputs had not changed since the last run.
  - Lint: 0 errors, 48 warnings.
  - Not run: `:backend:integrationTest` (needs Docker) and instrumented tests (needs an emulator).
- T1 `c59d464` "fix(app): retry an SOS that could not be created".
  - Changes: `createSos` returns whether an own SOS is active. On failure the episode stays closed and `WellbeingMemory.pendingSos` is stored, persisted with `commit()` as Base64 of the protocol encoding.
  - Every later evaluation retries it until an SOS exists, without a new question or countdown. Any own SOS clears it.
  - Also fixed: the tick read memory before awaiting Health Connect and could overwrite an answer saved meanwhile.
  - Evidence: `:app:testDebugUnitTest` passed 42 of 42 (7 new tests). A mutation check (`sosCreated` turned into a no-op) failed 2 tests, as expected.
- T2 `b79c97d` "fix(app): no SMS or call for an SOS from the simulated test reading".
  - Changes: `EscalationPlanner.testReadingOnly` is true when every heart-rate reading is `SIMULATED_SOURCE`, for an automatic SOS only. It is persisted as `own_sos_test_reading`, the planner returns NONE, and the new string is `esc_test_reading`.
  - Evidence: 45 of 45 passed (3 new tests).
- T3 `f02133c` "fix(app): texts claim only what the phone knows".
  - Changes:
    - `answeredIds()` helper in `ServerClient.kt`.
    - `ownSosUploadedAtMillis` replaces `lastUploadAtMillis`, which had no other user.
    - Reworded `setup_server_hint`, `esc_sms_sent`, the SMS log line and two comments.
    - New `HonestTextTest`.
  - Evidence: 50 of 50 passed (5 new tests).
- Final (writer): `run-gradle.ps1 -Name final -TaskLine "test :app:lintDebug"` on `f02133c` gave BUILD SUCCESSFUL in 37s, EXIT=0.
  - Lint: 0 errors, 48 warnings. The parent checked the report time (21:55:51), which is after the commit (21:55:08).
  - The core and backend suites were UP-TO-DATE. The commits change only `app/`.
- Parent spot check: `run-gradle.ps1 -Name spot -TaskLine ":app:testDebugUnitTest --rerun"` gave BUILD SUCCESSFUL, EXIT=0, 50 tests, 0 failures. The parent also read back the non-test diff and the test names.
- Review: route delegated writer (writer trigger). The assessment over `325bc9f..f02133c` gave risk medium, 10 files, 468 lines, `review_due` true (`slice_budget_reached`). The preflight STATUS (untracked `odd/` excluded) proposed `review.start`, which returned a consent request.
  - The user answered `granted`. The exact grant invocation created lineage `review-3c497d2922338233`: risk medium, one lens `review-reliability`, correction budget 200 lines.
  - The lens read only the lens context the provider issued, with the complete patches of the 10 paths. It returned 0 findings, inspection `completed`.
  - `capture-result`: the preflight gave `accepted`, then the state moved to `approved`. `acknowledge-approved` gave `acknowledged`, authority `burned`.
  - The reviewed boundary is now `f02133c`. Outcome: granted, approved, 0 findings.
- 2026-12-03: the user asked to push every change to GitHub, to continue on another laptop. This file was committed on `docs/kiro-evidence` so that it travels with the branch.

## Follow-ups (out of scope)

- Per-contact SMS confirmation and retries: `smsSent` is set on the first `RESULT_OK` from any contact.
- Relay consent step (team decision).
- The question notification text for a simulated reading (`strings.xml:217`).
- Purge an expired own SOS on refresh, so "This request expired" shows while the relay is off.
- Dashboard "Active SOS" card with unverified ACKs (the backend count was not checked).
- From the writer, open questions for the team:
  - Turning watch monitoring off drops a pending SOS. It is logged.
  - A pending SOS never expires.
  - "I need help" on a family check-in (`answerCheckin`) has no retry.
  - `esc_call_placed` shows even when the call failed.
  - `answeredIds` counts REJECTED answers, so "Reached the server" can show for an SOS the server refused.
  - A test-reading SOS is still uploaded. A server with a real SMS provider would notify contacts.
- Spec docs out of date after T1-T3:
  - `sos-management/design.md:60,71,166`
  - `sos-management/tasks.md:69` (11.3 is done)
  - `security-privacy/design.md:183`
  - `security-privacy/tasks.md:83`
- Pending items from the read-only pre-demo review of 2026-12-02 (the safety-reviewer agent and a mapper over the five `tasks.md` files). None is started.
  - Demo or safety:
    - Relay consent step. The team decides what SOS does before consent (security-privacy 17, sos-management 10.1).
    - An emergency number can be saved as a family contact, and the automatic call goes to `family.first()` (sos-management 11.2).
    - No vibration on the SOS press or during the countdown (sos-management 8.1).
    - A refused second SOS is silent: only the event log says "SOS already active" (sos-management 8.2).
    - The "Position at SOS time" line has no source (`core/lifesignal/src/main/kotlin/app/afterlight/lifesignal/RescuerTriage.kt:69`, location 10).
    - The rescuer's InboxCard shows no arrival time (sos-management 9.1, 9.2).
    - The SIMULATION badge scrolls out of view, and the simulated fix, names and times are not labelled (sos-management 12.1).
    - The Simulation tab does not say that emergency calling takes priority.
    - An unanswered check-in shows "Not asked yet." once its 6 h TTL ends (lifesignal-engine 15.1).
    - "No recent heart-rate data" has no "since <time>" (lifesignal-engine 12).
    - "Erase all" leaves `files/spike-events.csv` behind (sos-management 10.2).
    - The paired rescuer cannot be removed (security-privacy 12).
  - Submission:
    - Merge this branch into `main`, then tick the spec tasks that `325bc9f` and T1-T3 closed.
    - `docs/kiro-workflow.md`: the 8 answers of the official report are empty. The team writes them from what it did.
    - `docs/limitations.md` does not exist, although `.kiro/steering/product.md` refers to it.
    - The steering files refer to modules that do not exist (`core/domain`, `core/network`, `feature/*`). The real core modules are `crypto`, `lifesignal`, `mesh` and `protocol`.
    - `README.md` says the server notifies contacts, asks for JDK 17 (the backend needs 21), gives both 141 and 142 tests, says R8 is off, and calls shaking "context for an earthquake".
    - `app/build.gradle.kts` checks `isPresent`, so `-Pafterlight.testRelease=false` and `-Pafterlight.minify=false` still turn the option on.
    - The three-phone results in `docs/battery-test-matrix.md`, the video and a signed APK.
  - Hardware gate: the A to B to C run on three phones without Internet.

## Next step

- On the other laptop: `git fetch origin`, then `git switch docs/kiro-evidence`. In a new folder, clone first: `git clone https://github.com/EdisonGualle/afterlight-rescue.git`.
- Builds need a JDK 21 and the Android SDK. When `JAVA_HOME` is not set, `scripts/qa/run-gradle.ps1` falls back to `%USERPROFILE%\.jdks\jdk-21.0.13.1+2`, the JDK of the laptop where this work was done.
- Files that git does not carry (`docker/.env`, `keystore.properties`, the release key): see "Cómo seguir en otra laptop" and T3 in `docs/PENDIENTES_QA.md`.
- Then the team decides the merge into `main` (see Delivery under Settings), the open questions under Follow-ups, and which pending items to take before the demo.
