> **Written after the code (retro-spec), 2026-12-02.** `requirements.md` was written first, on 2026-11-23. The code was then built in chat-driven sessions and team commits, not by executing this task list. This document was reconstructed from the code and tests to record the as-built design, map it to the requirements and list the remaining work as open tasks.

# Implementation Plan

- [x] 1. Envelope acceptance checks
  - `EnvelopeValidator.validate`: header, version, payload size, TTL, clock skew, expiry, maxHops range, hop count and reference rule, then the Ed25519 signature.
  - _Requirements: R4.2, R4.4, R4.5, R5.1_
  - _Evidence: core/protocol/src/test/kotlin/app/afterlight/protocol/EnvelopeValidatorTest.kt_

- [x] 2. Store-carry-forward engine
  - `MeshNode` over the `MessageStore` port: `originate`, `inventory`, `missingFrom`, `envelopesFor` (+1 hop, ACKs and priority first inside a batch), `receive` (seen ids, fewest-hops copy, counts per rejection reason) and `purgeExpired`. `MeshSync.encounter` runs a session in memory.
  - _Requirements: R1.1, R1.2, R3.2, R3.3, R3.4, R4.1, R4.2, R4.3, R4.4, R5.3, R7.2_
  - _Evidence: core/mesh/src/test/kotlin/app/afterlight/mesh/MeshNodeTest.kt, CheckinAndHopsTest.kt (no direct test for R3.3 ordering or R3.4)_

- [x] 3. Delivery states and their labels
  - `DeliveryRecord`: `SAVED` in `originate`, `RECEIVED_BY_NODE` in `onReceipts`, `RECEIVED_BY_RESCUER` only for ACKs signed by `trustedRescuerKeys`, `EXPIRED` in `purgeExpired`.
  - The UI strings in `app/src/main/res/values/strings.xml` never say "delivered".
  - _Requirements: R6.1, R6.2, R6.3, R6.4_
  - _Evidence: core/mesh/src/test/kotlin/app/afterlight/mesh/MeshNodeTest.kt, MeshSessionTest.kt; labels: code only, no automated test_

- [x] 4. Storage cap and flood limits
  - `MeshLimits` and `enforceStorageCap`: expired first, then by type (SOS last), priority and age; own unexpired messages are kept. Per-origin cap and per-peer hourly limit in `receive`.
  - _Requirements: R5.1, R5.2, R11.1, R11.2_
  - _Evidence: core/mesh/src/test/kotlin/app/afterlight/mesh/MeshNodeTest.kt, SightingAndLimitsTest.kt_

- [x] 5. Radio session protocol
  - `SessionCodec` (inventory, request, envelopes and receipts frames with a version byte) and `MeshSession`. There is no role field.
  - _Requirements: R3.1, R3.5_
  - _Evidence: core/mesh/src/test/kotlin/app/afterlight/mesh/MeshSessionTest.kt_

- [x] 6. Sightings
  - `ReceiveOutcome.newSos` and `EnvelopeFactory.sighting` (own envelope, same recipient, `refersTo` the SOS). `MeshRuntime.createSighting` adds the app rules: paired rescuer only, fixed-node label and position, passenger consent and a coarse fix.
  - _Requirements: R9.1, R9.2, R9.3, R9.4, R9.5_
  - _Evidence: core/mesh/src/test/kotlin/app/afterlight/mesh/SightingAndLimitsTest.kt, app/src/test/kotlin/app/afterlight/rescue/simulation/MeshSimulationTest.kt; `MeshRuntime.createSighting`: code only, no automated test_

- [x] 7. Persistent store on Android
  - `SqliteMessageStore` with tables `messages`, `seen`, `cured`, `delivery_events` and `uploaded`; `inTransaction` wraps each received frame.
  - _Requirements: R1.1, R1.3, R3.5_
  - _Evidence: app/src/androidTest/kotlin/app/afterlight/rescue/DataLayerTest.kt (emulator; covers reopening the store, not `inTransaction`)_

- [x] 8. Nearby adapter and relay service
  - `MeshRuntime`: advertise and discover with `SERVICE_ID` and `P2P_CLUSTER`, the smaller name connects, one `MeshSession` per endpoint, fixed 30 s retry, inventory every 15 s. `RelayService` with its notification; `MeshPermissions` names missing permissions.
  - _Requirements: R2.1, R2.2, R2.3, R2.4, R8.1, R8.2_
  - _Evidence: app/src/androidTest/kotlin/app/afterlight/rescue/AppFlowTest.kt `relayStartsAsForegroundServiceWithoutCrashing` (emulator, service start and stop only); radio logic: code only, no automated test_

- [x] 9. Gateway upload
  - `ConnectivityWatcher`, `MeshRuntime.uploadPending` (batches of up to 100, 60 s wait after a failure) and `ServerClient.upload`; uploaded messages keep travelling. Server side in `backend/src/main/kotlin/app/afterlight/backend/sync/`.
  - _Requirements: R10.1, R10.2_
  - _Evidence: backend/src/test/kotlin/app/afterlight/backend/sync/SyncServiceTest.kt, SyncIntegrationTest.kt (server side only); app side: code only, no automated test_

- [ ] 10. Connection handling behind a `MeshTransport` interface
  - [ ] 10.1 Define `MeshTransport` in `core/mesh`, implement it with Nearby in the app, and move the tie-break and retry rules out of `MeshRuntime`.
    - _Requirements: R7.1, R2.3_
  - [ ] 10.2 Add a `FakeMeshTransport` for N nodes, with JVM tests for the tie-break and for discovery leading to one session.
    - _Requirements: R7.2, R2.2, R2.3_
  - [ ] 10.3 Replace the fixed 30 s retry with exponential backoff per endpoint, with a test.
    - _Requirements: R2.4_
  - [ ] 10.4 Limit simultaneous connections to a configured maximum and queue the rest, with a test.
    - _Requirements: R2.5_
  - [ ] 10.5 Close the link after one complete session, or change R2.2 to describe the open link.
    - _Requirements: R2.2_

- [ ] 11. Close the remaining engine and app gaps
  - [ ] 11.1 Exchange protocol version and role when a session starts; test it in `MeshSessionTest`.
    - _Requirements: R3.1_
  - [ ] 11.2 Order `inventory()` like `envelopesFor`, so the first requested batch holds ACKs and high-priority messages; add a test.
    - _Requirements: R3.3_
  - [ ] 11.3 Send receipts only for ids the node still holds after the storage cap runs; add a test.
    - _Requirements: R6.1_
  - [ ] 11.4 Log rejection counts per reason (codes only) in `MeshRuntime.onFrame`.
    - _Requirements: R5.3_
  - [ ] 11.5 Run `purgeExpired` while the relay is off too, so an own SOS reaches `EXPIRED` and no longer blocks a new SOS.
    - _Requirements: R6.4, R4.2_
  - [ ] 11.6 Resume the relay after the process is killed or the phone restarts, if it was on.
    - _Requirements: R1.3_
  - [ ] 11.7 Detect Bluetooth off and location services off, and say how to turn each on.
    - _Requirements: R8.2_

- [ ] 12. Add the missing automated tests
  - [ ] 12.1 A seen id is never requested, so nothing goes back to the peer it came from. The second assertion of "an id never seen before is wanted, a seen id is not" uses an expired id instead.
    - _Requirements: R3.2, R3.4, R4.1_
  - [ ] 12.2 A session cut after the `Request` frame finishes at the next encounter.
    - _Requirements: R3.5_
  - [ ] 12.3 Expired messages are evicted before any other message.
    - _Requirements: R5.2_
  - [ ] 12.4 No string in `strings.xml` says "delivered".
    - _Requirements: R6.3_
  - [ ] 12.5 Rules of `MeshRuntime.createSighting`: consent, coarse grid, fixed-node label and position, pairing.
    - _Requirements: R9.1, R9.4, R9.5_
  - [ ] 12.6 Upload batch selection, the 60 s wait, and forwarding after upload.
    - _Requirements: R10.1, R10.2_

- [ ] 13. Verify on real phones
  - [ ] 13.1 Three phones with no Internet: A creates an SOS, B carries it to rescuer C, and C's ACK returns to A. Record the result.
    - _Requirements: R2.1, R2.2, R2.3, R6.1, R6.2_
  - [ ] 13.2 Add a reboot case to `docs/battery-test-matrix.md`, run the screen-locked, background, battery-saver and reboot cases with the real relay, and record the results.
    - _Requirements: R8.1, R8.3, R1.3_
