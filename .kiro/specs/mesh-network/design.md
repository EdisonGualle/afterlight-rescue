> **Written after the code (retro-spec), 2026-12-02.** `requirements.md` was written first, on 2026-11-23. The code was then built in chat-driven sessions and team commits, not by executing this task list. This document was reconstructed from the code and tests to record the as-built design, map it to the requirements and list the remaining work as open tasks.

# Design: mesh-network

## Overview

Each phone runs one `MeshNode`, the store-carry-forward engine in `core/mesh`. A node stores a message before it sends anything. When two nodes meet, each sends the ids it can forward, asks for the ids it has never seen, receives them and answers with hop-level receipts. A node carries a message until it expires. An SOS also stops travelling when a trusted rescuer ACK for it arrives. The engine is pure Kotlin/JVM. On Android, `MeshRuntime` runs it over Nearby Connections (`Strategy.P2P_CLUSTER`) with a SQLite store. A phone with Internet also uploads what it carries to the optional sync server.

Automated coverage: JVM tests for the protocol, the engine and the session protocol; emulator tests for the SQLite store and for starting the relay service; backend tests with PostgreSQL. Nothing has been tested between real phones. Radio transfer, background operation, Doze, battery saver and reboot behaviour are not verified.

## Architecture

Gradle modules (`settings.gradle.kts`): `:core:protocol`, `:core:mesh`, `:core:crypto`, `:core:lifesignal`, `:app`, `:backend`. The `core/*` modules are pure Kotlin/JVM with Java 17 bytecode. There is no `core/network` or `core/database` module, and no Room or Hilt. In the table, `core/protocol/...` stands for `core/protocol/src/main/kotlin/app/afterlight/protocol/`, `core/mesh/...` for `core/mesh/src/main/kotlin/app/afterlight/mesh/`, and `app/...` for `app/src/main/kotlin/app/afterlight/rescue/`.

| File | Role |
|---|---|
| `core/protocol/.../Model.kt`, `HeaderCodec.kt`, `EnvelopeCodec.kt` | Envelope format. `hopCount` is outside the signed bytes (`SignedBytes.of`). |
| `core/protocol/.../EnvelopeValidator.kt` | Stateless acceptance checks. The backend uses the same class. |
| `core/mesh/.../MeshNode.kt` | `MeshNode`, and `MeshSync.encounter`, which runs one session between two nodes in memory. |
| `core/mesh/.../MeshSession.kt` | `SessionFrame`, `SessionCodec` and `MeshSession`: the session protocol over any byte link. |
| `core/mesh/.../MessageStore.kt` | `MessageStore` port and `InMemoryMessageStore`. |
| `core/mesh/.../MeshModel.kt` | `DeliveryState`, `DeliveryRecord`, `StoredMessage`, `InventoryEntry`, `MeshLimits`, `ReceiveOutcome`. |
| `core/mesh/.../EnvelopeFactory.kt` | Builds signed SOS, ACK, SIGHTING and check-in envelopes. `MessageSigner` port. |
| `app/.../mesh/MeshRuntime.kt` | Nearby adapter and state holder (`StateFlow<MeshUiState>`). |
| `app/.../mesh/RelayService.kt` | Foreground service that starts and stops `MeshRuntime`. Also `MeshPermissions`. |
| `app/.../data/SqliteMessageStore.kt` | `MessageStore` on plain SQLite (`mesh.db`). |
| `app/.../gateway/ServerClient.kt` | `ServerClient.upload` and `ConnectivityWatcher`. |
| `app/.../simulation/MeshSimulation.kt` | Three in-memory nodes on one phone with the real engine, signatures and HPKE. |
| `app/.../spike/*.kt` | Radio test tab. Service id `app.afterlight.rescue`, a raw test envelope every 15 s, no sessions. |
| `backend/src/main/kotlin/app/afterlight/backend/sync/` | `POST /api/v1/sync/messages`: validation and PostgreSQL storage. |

`AfterlightApp` creates one `MeshRuntime` with one `SqliteMessageStore` by hand. `RealModeScreen` calls `MeshRuntime` and collects its state; real mode has no ViewModel.

```mermaid
flowchart LR
  UI["ui/RealModeScreen"] --> RT["mesh/MeshRuntime"]
  SVC["mesh/RelayService"] -->|"start, stop"| RT
  RT -->|"advertise, discover, bytes (P2P_CLUSTER)"| NB["Nearby Connections"]
  RT --> SES["MeshSession"]
  RT --> NODE["MeshNode"]
  SES --> NODE
  NODE --> VAL["EnvelopeValidator"]
  NODE -->|"MessageStore port"| DB["data/SqliteMessageStore"]
  RT -->|"uploadPending"| GW["gateway/ServerClient"]
  GW -->|"POST /api/v1/sync/messages"| BE["backend SyncController"]
```

## Components and interfaces

**`MeshNode`.** Not thread-safe; `MeshRuntime` calls it only from its `afterlight-mesh` thread.
- `originate(envelope, now)` validates, stores the message as `own`, marks its id seen and records `SAVED`; for an own ACK it applies the ACK instead. It throws `IllegalArgumentException` for an invalid own message.
- `inventory(now)` returns `InventoryEntry(id, expiresAt)` for each forwardable message: unexpired, `hopCount < maxHops`, and not an acknowledged SOS.
- `missingFrom(remote, now)` keeps the ids that are unexpired, never seen and not acknowledged, at most 50 (`maxBatchSize`).
- `envelopesFor(ids, now)` returns those envelopes, ACKs first, then higher priority, then newest, at most 50, each with `hopCount + 1`.
- `receive(envelopes, from, now)` validates each envelope, counts seen ids as duplicates, applies the per-origin and per-peer limits, stores the rest, applies trusted ACKs and enforces the storage cap. It returns `ReceiveOutcome`: receipts, counts, rejections per reason, and `newSos` (SOS stored for the first time).
- `onReceipts(ids, peer, now)` moves own messages from `SAVED` to `RECEIVED_BY_NODE`.
- `purgeExpired(now)` deletes expired messages, adds `EXPIRED` to own records without a rescuer ACK, and drops expired seen and cured ids.
- Only an ACK signed by a key in `trustedRescuerKeys` marks its SOS as cured. A node that trusts the key stops forwarding that SOS; a relay deletes it, while its origin and its addressed rescuer keep it. Other ACKs are carried and change nothing.

**`SessionCodec` and `MeshSession`.** Frames are `Inventory`, `Request`, `Envelopes` and `Receipts`: magic `AS`, a version byte (`VERSION = 1`), the type, then the body, with at most 1000 ids or 64 envelopes. `decodeOrNull` returns null for malformed, truncated or other-version bytes. `MeshSession(node, peer, send)`: `start` sends the inventory; `onFrame` answers an inventory with a request, a request with envelopes and envelopes with receipts, and applies receipts. These are the steps of `MeshSync.encounter`.

**`MessageStore`.** Messages, seen ids (kept after a message is deleted, until its expiry), cured ids and delivery records. `SqliteMessageStore` adds `inTransaction`, `isUploaded`, `markUploaded` and `eraseAll`.

**`MeshRuntime`.**
- `start()` picks a random endpoint name (`AL-` plus 6 characters), calls `startAdvertising` and `startDiscovery` with `SERVICE_ID = "app.afterlight.rescue.mesh"`, and starts a 15 s tick.
- Only the side with the smaller endpoint name calls `requestConnection`. Every incoming link is accepted; the code comment says authenticity comes from envelope signatures.
- On `STATUS_OK` it opens one `MeshSession` per endpoint. Frames travel as `Payload.fromBytes`. Each received frame is handled inside `SqliteMessageStore.inTransaction`.
- `tick()` runs `purgeExpired`, retries unconnected discovered peers (same tie-break) at most every 30 s (`RETRY_MILLIS`), resends the inventory on every open link, and calls `uploadPending`.
- `createSighting` runs for each `newSos` when this phone is paired with the rescuer the SOS is addressed to. A fixed node sends its configured label and position. Any other phone needs `sightingsConsent` and sends its current fix after `coarsened()` (0.01° grid), labelled "Passing phone". The payload is sealed to the rescuer key only.
- `uploadPending` runs only when a server URL is set and Internet is validated. It sends up to 100 unexpired SOS, SIGHTING and ACK envelopes not uploaded yet, and marks each one the server answered for. After a failure the tick waits 60 s. A new SOS or ACK, an accepted frame, or newly validated Internet triggers an attempt at once.

**`RelayService`.** Foreground service with an ongoing notification ("AFTERLIGHT relay active"), type `connectedDevice`, plus `location` when that permission is granted. Only the relay button or the SOS button starts it. `onStartCommand` returns `START_NOT_STICKY`.

**Backend sync.** `SyncController` accepts 1 to 100 envelopes. `SyncService.ingest` validates each with `EnvelopeValidator`, inserts new ids once (`ON CONFLICT (id) DO NOTHING`) and answers `ACCEPTED`, `DUPLICATE` or `REJECTED` per item. `ExpiredEnvelopePurger` deletes expired rows.

## Data models

- `EnvelopeHeader` (signed): version, id, type, originPseudonym, recipientKeyId, createdAt, expiresAt, priority, maxHops, refersTo, senderSigningKey. `Envelope`: header bytes, encrypted payload, signature and the unsigned `hopCount`.
- `MessageType`: SOS, ACK, CHECKIN_REQUEST, CHECKIN_RESPONSE, SIGHTING. ACK, SIGHTING and CHECKIN_RESPONSE must carry `refersTo`; the others must not.
- `EnvelopeFactory` defaults: SOS TTL 24 h, max hops 10, priority HIGH. ACK and SIGHTING expire with their SOS but live at least 60 s. SIGHTING priority is NORMAL.
- `ProtocolLimits`: payload up to 16 KiB, TTL up to 24 h, clock skew up to 5 min, maxHops 1 to 16.
- `MeshLimits` (the app uses the defaults): 500 stored messages, 20 stored per origin pseudonym, batches of 50, 100 accepted per peer per hour.
- `DeliveryRecord(messageId, events)`: ordered `DeliveryEvent(state, atMillis, via)`. The current state is the last event.
- `StoredMessage(header, envelope, receivedAtMillis, receivedFrom, own)`.
- SQLite tables (`SqliteMessageStore.onCreate`): `messages` (envelope in wire format), `seen`, `cured`, `delivery_events`, `uploaded`. `DB_VERSION = 1`; `onUpgrade` does nothing.

## Error handling

- Decoders return null instead of throwing (`SessionCodec`, `EnvelopeCodec`, `HeaderCodec`). `MeshSession.onFrame` ignores such frames, and `SqliteMessageStore` skips rows that no longer decode.
- `EnvelopeValidator` runs cheap checks before the signature and returns one `RejectionReason`. `MeshNode.receive` drops the envelope and counts the reason name, or `RATE_LIMITED`. No content is kept. `MeshRuntime.onFrame` does not log these counts.
- `MeshRuntime` runs engine work on one thread and HTTP on `afterlight-io`. Exceptions are caught and become a `RuntimeProblem` (for example `SOS_FAILED`, `ACK_FAILED`, `UNEXPECTED`) or an event line that names only the exception class.
- A failed connection stays in `discovered` for the next retry. Advertising and discovery failures are logged by exception class.
- `RelayService` retries without the `location` type if Android refuses it, and stops itself if that also fails.
- Known weaknesses in the current code (some are also listed in `docs/PENDIENTES_QA.md`):
  - Deduplication uses the message id only. A message that reuses a real SOS id, signed by another key, makes a node ignore the real SOS if it arrives first.
  - Receipts are not authenticated. A node sends a receipt for every id it accepts or has seen, also when the storage cap evicts that message in the same call.
  - If a `Receipts` frame is lost, the sender stays at `SAVED` for that peer, because the peer never asks for the id again.
  - The result of `sendPayload` is not checked.
  - The per-peer window is keyed by the endpoint name the peer picks, which changes at every relay start. It is kept in memory only and resets when `MeshRuntime` rebuilds the node.
  - `purgeExpired` runs only from the tick. With the relay off, an expired own SOS keeps its last state, `ownSosActive()` stays true, and `createSos` refuses a new SOS until a tick runs.
  - The backend checks each signature against the key in the header, not against paired rescuer keys. Its notification provider, `LoggingNotificationDispatcher`, only writes to the log, while the app string `real_uploaded_at` says "your contacts are being notified".

## Testing strategy

The `core/*` and `app/src/test` tests use Kotest, with `checkAll` for property tests. The backend and emulator tests use JUnit. `gradlew test` runs the JVM tests, `:backend:integrationTest` needs Docker, and `:app:connectedDebugAndroidTest` needs an emulator or a phone. Each of the five candidate properties in `requirements.md` has a property test.

- `core/protocol/src/test/kotlin/app/afterlight/protocol/EnvelopeValidatorTest.kt`: flipping any bit of header, payload or signature is rejected; any `hopCount` up to `maxHops` stays valid and any above is rejected; `canForward`; expiry, TTL, clock skew, size, version, maxHops range, references, wrong key, malformed header.
- `core/protocol/src/test/kotlin/app/afterlight/protocol/PayloadCodecTest.kt`: a `coarsened()` fix stays in one grid cell and never claims more accuracy.
- `core/mesh/src/test/kotlin/app/afterlight/mesh/MeshNodeTest.kt`: decisive demo A→B→C with the ACK back to A; trusted and untrusted ACKs; properties for idempotence, the hop bound, expiry and purge, and convergence on random connected graphs of 2 to 8 nodes; storage cap; per-origin limit; tampered envelope; invalid own message. The second assertion of "an id never seen before is wanted, a seen id is not" uses an expired id, not a seen one.
- `core/mesh/src/test/kotlin/app/afterlight/mesh/MeshSessionTest.kt`: the A→B→C flow through encoded frames, with a private `Link` between two sessions; frame round trips; random bytes never crash a session; every truncation of a valid frame is rejected.
- `core/mesh/src/test/kotlin/app/afterlight/mesh/SightingAndLimitsTest.kt`: metro scenario with real HPKE (`PayloadSealer`): the passenger cannot open the SOS, a fixed-node sighting reaches the rescuer, family can open the SOS. Also `newSos` only on first storage, sighting expiry and recipient, the per-peer limit, and a sighting flood that cannot evict an SOS.
- `core/mesh/src/test/kotlin/app/afterlight/mesh/CheckinAndHopsTest.kt`: a later honest copy undoes an inflated `hopCount`; a copy with more hops never replaces the stored one; a check-in round trip.
- `app/src/test/kotlin/app/afterlight/rescue/simulation/MeshSimulationTest.kt`: `MeshSimulation` with the real engine, signatures, HPKE and LifeSignal rules. Radio, clock, GPS and watch are simulated; `PLATFORM_LABEL` and `WATCH_SOURCE` end in "(simulated)".
- `app/src/androidTest/kotlin/app/afterlight/rescue/DataLayerTest.kt` (emulator): `meshOverRealSqliteSurvivesRestartAndStillDeduplicates` reopens A's store, runs A→B→C and the ACK back on three SQLite files, and checks that a reopened B does not ask for the id again.
- `app/src/androidTest/kotlin/app/afterlight/rescue/AppFlowTest.kt` (emulator): `relayStartsAsForegroundServiceWithoutCrashing` and `pressingSosCountsDownThenSavesTheRequest`.
- `backend/src/test/kotlin/app/afterlight/backend/sync/`: `SyncServiceTest` (JVM), `SyncIntegrationTest` and `SyncControllerTest` (tag `integration`, PostgreSQL in Testcontainers).

Not verified: anything between two devices (discovery, connection, tie-break, retry, transfer, the Nearby payload size limit), screen-locked and background operation, Doze, battery saver and reboot. `MeshRuntime` and the app side of `ServerClient` have no unit tests. `scripts/qa/README.md` records one emulator run of `scripts/qa/app-e2e.ps1` in which an SOS reached the Docker stack. `docs/battery-test-matrix.md` has no results.

## Requirement coverage

Test files are in the directories listed in Testing strategy. "Code only" means no automated test covers that part.

| ID | Status | Evidence |
|---|---|---|
| R1.1 | Done, tested | `MeshNode.originate` stores before anything is sent. `MeshNodeTest.kt` "decisive demo…" (`SAVED` before the first encounter); `DataLayerTest.kt` `meshOverRealSqliteSurvivesRestartAndStillDeduplicates` and `AppFlowTest.kt` `pressingSosCountsDownThenSavesTheRequest` (emulator) |
| R1.2 | Done, tested | Own unexpired messages are not evicted, and an ACK does not delete them. `MeshNodeTest.kt` "storage cap evicts other nodes' messages first…", "property: an expired message is never forwarded and is purged" |
| R1.3 | Partial | Restore: `DataLayerTest.kt` `meshOverRealSqliteSurvivesRestartAndStillDeduplicates` reopens the store (emulator). Resume: not done. `RelayService.kt` returns `START_NOT_STICKY`, `AndroidManifest.xml` has no boot receiver, and only a user action starts the relay |
| R2.1 | Needs real phones | `MeshRuntime.kt` `start` (`SERVICE_ID`, `P2P_CLUSTER`). `AppFlowTest.kt` `relayStartsAsForegroundServiceWithoutCrashing` only waits for the "node started as AL-" event on one emulator |
| R2.2 | Partial | `MeshRuntime.kt` `onConnectionResult` opens a `MeshSession`; the link is not closed after the session (see Deviations). Code only |
| R2.3 | Needs real phones | `MeshRuntime.kt` `onEndpointFound` and `retryConnections`: only the smaller name connects. Code only |
| R2.4 | Partial | `MeshRuntime.kt` `retryConnections`: fixed 30 s per endpoint, not exponential. Code only |
| R2.5 | Not done | No limit. `onConnectionInitiated` accepts every connection |
| R3.1 | Partial | `MeshSession.kt`: a version byte in every frame and the inventory in `start`; no role. `MeshSessionTest.kt` "every frame type round-trips" |
| R3.2 | Done, tested | `MeshNode.missingFrom`. `MeshNodeTest.kt` idempotence and convergence properties; `DataLayerTest.kt` (a reopened B does not ask for a seen id) |
| R3.3 | Partial | `MeshNode.envelopesFor` sorts ACKs, then priority, then newest, inside one batch of up to 50. Which ids get requested follows the peer's inventory order. No test |
| R3.4 | Done, code only | No explicit check: the source peer has the id in `seen`, so its `missingFrom` never asks for it. No test |
| R3.5 | Done, code only | `MeshRuntime.kt` `onFrame` handles each frame in one SQLite transaction. `MeshSessionTest.kt` "property: every truncation of a valid frame is rejected" covers cut frames only |
| R4 | Done, tested | `MeshNodeTest.kt` (idempotence, hop and expiry properties, hop count 2 in the decisive demo); `CheckinAndHopsTest.kt`; `EnvelopeValidatorTest.kt` (expiry, TTL, hop limit, `canForward`). R4.1 has a deviation |
| R5.1 | Done, tested | `EnvelopeValidatorTest.kt` "payload above the size limit is rejected"; `MeshNodeTest.kt` "storage cap…", "per-origin rate limit rejects floods from a single pseudonym" |
| R5.2 | Done, tested | `MeshNode.enforceStorageCap`. `MeshNodeTest.kt` "storage cap…"; `SightingAndLimitsTest.kt` "a flood of sightings cannot evict a stored SOS when storage is full". The expired-first order has no test |
| R5.3 | Partial | `MeshNodeTest.kt` "a tampered envelope is rejected and not stored" (one count per reason, nothing stored). `MeshRuntime.kt` `onFrame` ignores `ReceiveOutcome.rejected` |
| R6.1 | Done, tested | `MeshNode.onReceipts`. `MeshNodeTest.kt` "decisive demo…" (`via` is "B"); `MeshSessionTest.kt`; `DataLayerTest.kt`; `MeshSimulationTest.kt` |
| R6.2 | Done, tested | `MeshNode.applyAck`. `MeshNodeTest.kt` "decisive demo…", "an ACK from an untrusted key is carried but…"; `MeshSessionTest.kt` |
| R6.3 | Done, code only | `app/src/main/res/values/strings.xml` `delivery_saved`, `delivery_received_by_node`, `delivery_received_by_rescuer`. No string under `app/src/main` contains "delivered". No test |
| R6.4 | Done, tested | `MeshNode.purgeExpired`. `MeshNodeTest.kt` "property: an expired message is never forwarded and is purged". On the phone it runs only from the relay tick |
| R7 | Partial | No `MeshTransport` or `FakeMeshTransport`. The engine sees only bytes (`MeshSession` `send` and `onFrame`); `MeshRuntime.kt` calls Nearby directly. N-node tests use `MeshSync.encounter` (`MeshNodeTest.kt` convergence property) and `Link` in `MeshSessionTest.kt` |
| R8.1 | Needs real phones | `RelayService.kt`. `AppFlowTest.kt` `relayStartsAsForegroundServiceWithoutCrashing` starts and stops it on an emulator |
| R8.2 | Partial | `MeshPermissions` (`RelayService.kt`) and `RelayControls` (`ui/RealModeScreen.kt`) name missing permissions and offer grant and settings buttons. Bluetooth and location services are not checked. No test |
| R8.3 | Needs real phones | `docs/battery-test-matrix.md` has no results and no reboot case, and was written for the spike tab |
| R9.1 | Done, tested | `ReceiveOutcome.newSos`, `EnvelopeFactory.sighting`. `SightingAndLimitsTest.kt` "metro scenario…", "newSos lists an SOS only the first time it is stored"; `MeshSimulationTest.kt` "manual path…". `MeshRuntime.createSighting` has no test |
| R9.2 | Done, tested | A sighting is its own envelope with `refersTo`. `SightingAndLimitsTest.kt` "metro scenario…" |
| R9.3 | Done, tested | `SightingAndLimitsTest.kt` "a sighting never outlives its SOS and is addressed to the same recipient", "metro scenario…" |
| R9.4 | Done, code only | `MeshRuntime.createSighting` requires `sightingsConsent` (off by default) and uses `LocationFix.coarsened()`. Only `coarsened()` is tested (`PayloadCodecTest.kt`) |
| R9.5 | Done, code only | `MeshRuntime.createSighting` uses `fixedNodeLabel` and `fixedNodePosition`. Only the simulation's own fixed node is tested (`MeshSimulationTest.kt`) |
| R10 | Done, code only | `MeshRuntime.uploadPending`, `ServerClient.upload`, `ConnectivityWatcher`; forwarding ignores the `uploaded` table. Server side: `SyncServiceTest.kt`, `SyncIntegrationTest.kt`. The app side has no test |
| R11 | Done, tested | `SightingAndLimitsTest.kt` "one peer cannot flood a node by rotating origin pseudonyms", "a flood of sightings cannot evict a stored SOS when storage is full"; `MeshNodeTest.kt` "per-origin rate limit…" |

## Deviations from the requirements

- No `MeshTransport`, `FakeMeshTransport` or `core/network` (R7). The engine reaches the radio only through the `send` function and `onFrame` of `MeshSession`. `MeshRuntime` calls Nearby directly, so the discovery and connection logic has no fake and no JVM test.
- Plain SQLite instead of Room. `README.md` says why: to keep the build free of annotation processing. The `MessageStore` KDoc still says the app uses Room.
- Links stay open (R2.2). After the first session, `MeshRuntime` resends the inventory on every tick and after storing new messages. A link closes only when Nearby reports a disconnect or the relay stops.
- Retries use a fixed 30 s interval per endpoint, not exponential backoff (R2.4). The `retryConnections` KDoc says "with backoff".
- The per-origin limit caps stored messages per origin pseudonym (20); it is not a rate over time (R5.1). Pseudonyms rotate hourly (`DeviceIdentity.PSEUDONYM_PERIOD_MILLIS`). The time-based limit is per peer (R11.1); the `MeshLimits` KDoc says "origin pseudonyms are easy to rotate, peers less so".
- Eviction ranks message type before priority (R5.2): check-ins first, then sightings, then ACKs, SOS last. This replaces a reserved share of storage (R11.2). The KDoc says SOS go last "so a flood of other messages cannot push one out", and that ACKs stay longer than sightings "because they stop SOS forwarding".
- A seen id is not fully ignored (R4.1). The node still returns a receipt, and when the same signed bytes arrive with fewer hops it keeps that hop count. The KDoc says why: `hopCount` is outside the signature, so a malicious relay could raise it to stop the message.
- R3.4 has no explicit rule. The peer a message came from has its id in `seen`, so it never asks for it back.
- Sightings exist only when the phone is paired with the SOS's rescuer; the KDoc says only then does it know the key. A sighting is also created when no position is known (`fix = null`), while R9.1 asks for a known position.
- The gateway also uploads ACKs, "so the rescue center sees what is confirmed", and treats `REJECTED` as final, because retrying it forever "would block the ones behind it" (both from KDoc).
- Added beyond the requirements: a trusted ACK stops forwarding of its SOS on every node that trusts that rescuer key. Check-in messages travel through the same engine.
