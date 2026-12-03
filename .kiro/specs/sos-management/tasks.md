> **Written after the code (retro-spec), 2026-12-02.** `requirements.md` was written first, on 2026-11-23. The code was then built in chat-driven sessions and team commits, not by executing this task list. This document was reconstructed from the code and tests to record the as-built design, map it to the requirements and list the remaining work as open tasks.

# Implementation Plan

- [x] 1. SOS countdown, creation and mesh queue in `MeshRuntime`
  - 5 s cancellable countdown, without haptics (see 8.1); `createSos` seals a `SosPayload` with the current and last known fix, or none, and stores it with `MeshNode.originate` before any network step.
  - _Requirements: R1.1, R1.2, R1.3, R8.1_
  - _Evidence: app/src/androidTest/kotlin/app/afterlight/rescue/AppFlowTest.kt; core/protocol/src/test/kotlin/app/afterlight/protocol/PayloadCodecTest.kt; app/src/test/kotlin/app/afterlight/rescue/notify/FamilySmsTest.kt_

- [x] 2. Citizen delivery timeline, expiry and notices
  - `CitizenPanel` shows `SAVED`, `RECEIVED_BY_NODE` and `RECEIVED_BY_RESCUER` with times, an expiry line that offers a new SOS, and "Delivery is not guaranteed"; Real mode opens with the emergency-call notice.
  - _Requirements: R1.5, R2.1, R2.2, R2.3_
  - _Evidence: core/mesh/src/test/kotlin/app/afterlight/mesh/MeshNodeTest.kt; app/src/androidTest/kotlin/app/afterlight/rescue/DataLayerTest.kt; the notices (R1.5, R2.2) are code only, no automated test_

- [x] 3. Rescuer inbox, evidence card and signed ACK
  - `MeshRuntime.refresh` lists and opens SOS for this key; `InboxCard` shows level, evidence with ages, hops and the closing line; `acknowledge` signs an ACK with `EnvelopeFactory.ack`.
  - _Requirements: R3.1, R3.2, R3.3, R10.1, R10.2_
  - _Evidence: app/src/test/kotlin/app/afterlight/rescue/simulation/MeshSimulationTest.kt; core/lifesignal/src/test/kotlin/app/afterlight/lifesignal/RescuerTriageTest.kt; core/mesh/src/test/kotlin/app/afterlight/mesh/MeshSessionTest.kt; app/src/androidTest/kotlin/app/afterlight/rescue/AppFlowTest.kt (simulationShowsTheMetroScenarioToTheRescuer)_

- [x] 4. Persistence and erase
  - `mesh.db` keeps messages with their receive time, seen and cured ids, timelines and uploads; `AppSettings` keeps the own SOS id; `eraseAll` wipes store, settings and keys.
  - _Requirements: R3.4, R4.1, R4.2_
  - _Evidence: app/src/androidTest/kotlin/app/afterlight/rescue/DataLayerTest.kt (the receive time and the store wipe are not asserted)_

- [x] 5. Emergency contacts and server registration
  - Family contacts from the system picker or typed in, at most 3; a separate rescuer pairing; registration only from the "Register my contacts with the server" button.
  - _Requirements: R7.1, R7.2, R7.3_
  - _Evidence: app part is code only, no automated test; server part: backend/src/test/kotlin/app/afterlight/backend/users/RegistrationAndNotificationTest.kt, UsersIntegrationTest.kt_

- [x] 6. Notification paths: SMS, call, dialer, upload and notify-once
  - `EscalationPlanner` sends the `FamilySms` text, retries every 60 s and calls the first contact once for an automatic SOS; "Call <number>" opens the dialer.
  - `uploadPending` posts SOS, SIGHTING and ACK envelopes when a validated network exists; `NotificationService` claims one row per SOS id.
  - _Requirements: R8.2, R8.3, R8.4, R8.5, R8.6_
  - _Evidence: app/src/test/kotlin/app/afterlight/rescue/RealModeLogicTest.kt; app/src/test/kotlin/app/afterlight/rescue/notify/FamilySmsTest.kt; backend/src/test/kotlin/app/afterlight/backend/sync/SyncServiceTest.kt; backend/src/test/kotlin/app/afterlight/backend/users/UsersIntegrationTest.kt; backend/src/test/kotlin/app/afterlight/backend/messaging/KafkaIntegrationTest.kt. Sending, calling, dialing and the app upload are code only._

- [x] 7. Simulation, Real and Radio test tabs, with diagnostics
  - Simulation, the first tab, runs A, B and C with the real engine, signatures, encryption and LifeSignal rules under a SIMULATION banner; Real mode uses Nearby, location, sensors, Health Connect and contacts.
  - Real mode shows connected-phone and carried-message counts and the last 20 timed event-log lines, which include SMS, call and upload attempts; Radio test runs a separate test node.
  - _Requirements: R6.1, R6.2, R6.3, R6.4, R8.7, R9.1, R9.2, R9.3_
  - _Evidence: app/src/test/kotlin/app/afterlight/rescue/simulation/MeshSimulationTest.kt; app/src/androidTest/kotlin/app/afterlight/rescue/AppFlowTest.kt (relayStartsAsForegroundServiceWithoutCrashing reads the event log)_

- [ ] 8. Close the gaps in the citizen flow
  - [ ] 8.1 Add haptic feedback on the SOS press and on each countdown second in `CitizenPanel`.
    - _Requirements: R1.1_
  - [ ] 8.2 Tell the person in `CitizenPanel` when `createSos` refuses a second SOS; then decide whether R1.4 needs a real replacement and either amend R1.4 or build it.
    - _Requirements: R1.4_
  - [ ] 8.3 Check `expiresAtMillis` in `ownSosActive()` and in the timeline, so an expired SOS shows as expired and never blocks a new one while the relay is off.
    - _Requirements: R1.4, R2.3_

- [ ] 9. Close the gaps in the rescuer view
  - [ ] 9.1 Show the local received time (`InboxItem.receivedAtMillis`) on each `InboxCard` and assert it in a test.
    - _Requirements: R3.2, R3.4_
  - [ ] 9.2 Add the source to the "Position at SOS time" line and show the number of relays next to the hop count.
    - _Requirements: R10.1_

- [ ] 10. Close the gaps in consent, erase and contacts
  - [ ] 10.1 Before the first relay start, from the button or from SOS, explain the storage of others' encrypted messages and the battery use, and record consent.
    - _Requirements: R5.1_
  - [ ] 10.2 Delete `files/spike-events.csv` in `MeshRuntime.eraseAll` and add an instrumented test that the store tables, settings and keys are empty afterwards.
    - _Requirements: R4.2_
  - [ ] 10.3 Show the paired rescuer as the first entry of "Emergency contacts", without a Remove button.
    - _Requirements: R7.1_

- [ ] 11. Close the gaps in the notification paths
  - [ ] 11.1 Track the SMS result per contact, so a failed SMS to one contact is retried after another one succeeded.
    - _Requirements: R8.2_
  - [ ] 11.2 Refuse emergency numbers as family contacts, so the automatic SMS and call never target one.
    - _Requirements: R8.2, R8.3, R8.4_
  - [ ] 11.3 Show "Reached the server" only when the own SOS id is marked uploaded, and remove the claim that contacts are notified from `real_uploaded_at` and `setup_server_hint` while the provider is log-only.
    - _Requirements: R8.6, R8.7_
  - [ ] 11.4 Persist a log of the own SOS paths (mesh, SMS, call, upload, manual buttons) with times and show it in `CitizenPanel`.
    - _Requirements: R8.7_
  - [ ] 11.5 Configure a real SMS or push `NotificationDispatcher` bean (needs a provider account) and check one message per SOS with three gateways.
    - _Requirements: R8.6_

- [ ] 12. Close the gaps in labels and diagnostics
  - [ ] 12.1 Keep the SIMULATION badge visible while scrolling and mark the simulated GPS fix, names and times as simulated.
    - _Requirements: R6.4, R9.2_
  - [ ] 12.2 Mark the debug Health Connect test reading as simulated wherever it is shown or sent, or remove its button from Real mode.
    - _Requirements: R9.3_
  - [ ] 12.3 List neighbour names and outbox entries (id, type, state, expiry, never content) in Real mode.
    - _Requirements: R6.1_

- [ ] 13. Verify on physical phones and record the results in `docs/battery-test-matrix.md`
  - [ ] 13.1 Three phones, no Internet: A's SOS reaches rescuer C through B, C confirms receipt, and A shows `RECEIVED_BY_RESCUER`.
    - _Requirements: R2.1, R3.1, R3.3, R8.1_
  - [ ] 13.2 With a SIM: the automatic SMS reaches each contact and is retried without signal, and an automatic SOS calls the first contact once.
    - _Requirements: R8.2, R8.3_
  - [ ] 13.3 Relay phone B, with a server URL set, gains Internet after receiving A's SOS and uploads it without user action.
    - _Requirements: R8.5_
  - [ ] 13.4 On Android 13 or later with location denied, the SOS travels and the rescuer sees "No current position".
    - _Requirements: R5.2_
  - [ ] 13.5 Outdoors, the SOS carries a GPS fix with accuracy and age; after a reboot the timeline and the inbox are unchanged.
    - _Requirements: R1.2, R4.1_
