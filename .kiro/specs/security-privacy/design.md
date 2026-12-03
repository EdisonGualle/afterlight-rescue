> **Written after the code (retro-spec), 2026-12-02.** `requirements.md` was written first, on 2026-11-23. The code was then built in chat-driven sessions and team commits, not by executing this task list. This document was reconstructed from the code and tests to record the as-built design, map it to the requirements and list the remaining work as open tasks.

# Design: security-privacy

## Overview

Messages cross the phones of strangers and, optionally, a sync server. Three mechanisms protect them:

- **Authenticity and integrity.** Each envelope carries an Ed25519 signature over its header and encrypted payload. Phones and the server check it with the shared `EnvelopeValidator` before they store anything.
- **Confidentiality.** SOS, sighting and check-in contents are sealed with HPKE (RFC 9180, via Tink) to one to four recipient keys. Relays that are not recipients, and the server, cannot open them.
- **Abuse resistance.** The validator bounds size, TTL, hops and clock skew. The mesh engine adds per-origin and per-peer limits and a storage cap.

Trust comes only from pairing: a citizen saves a rescuer's two public keys from an `AL1:` code (QR or text). Radio links are not trusted. `MeshRuntime` accepts every Nearby connection, and its comment says authenticity comes from envelope signatures, not from the radio. The optional server adds key registration by signed challenge, encrypted contacts and notification rules.

Verified so far: JVM tests, instrumented tests on an Android emulator, and the Docker stack. Nothing has run between real phones. The server's only notification provider writes to its log.

## Architecture

App paths below are under `app/src/main/kotlin/app/afterlight/rescue/`.

| Path | Role in this spec |
|---|---|
| `core/protocol` (pure JVM, Java 17 bytecode) | Envelope format, signed bytes, `EnvelopeValidator`, payload codecs, `RegistrationMessage`. Used by the app and the backend. |
| `core/crypto` (pure JVM) | `PayloadSealer` (HPKE). Tink is `compileOnly`: the app brings `tink-android`, tests bring `tink`. The backend does not depend on it. |
| `core/mesh` (pure JVM) | `MeshNode` (checks, trusted ACKs, limits), `MeshSession`, `EnvelopeFactory` with the `MessageSigner` port. |
| `identity/DeviceIdentity.kt` | Device keys wrapped by an Android Keystore key; `originPseudonym` values. |
| `data/AppSettings.kt`, `ui/QrCode.kt`, `ui/RealModeScreen.kt` | Pairing code, fingerprint, QR, trusted rescuer, family pairings. |
| `mesh/MeshRuntime.kt` | Nearby adapter, advertised name, sealing of every SOS, trust wiring, gateway upload. |
| `gateway/ServerClient.kt` | Registration and upload over HTTP(S). |
| `backend/src/main/kotlin/app/afterlight/backend/` | `sync/*`, `users/*`, `notify/*`, `dashboard/DashboardApi.kt`, `web/RejectedRequestAdvice.kt`, `config/*`. |
| `docker/compose.yaml` | Backend and dashboard ports bound to `127.0.0.1` by default; database and Kafka not published. |

Dependencies are wired by hand in `AfterlightApp.kt`. Message flow as built (the radio links have not been tested between real phones):

```mermaid
flowchart LR
  A["Citizen: seal and sign SOS"] -->|Nearby| B["Relay: verify, store, forward"]
  B -->|Nearby| C["Rescuer: verify, open, sign ACK"]
  C -->|signed ACK, empty payload| B
  B -->|signed ACK| A
  B -.->|any phone with Internet and a server URL| S["Backend: verify, store, notify via log"]
```

What each party can read:

- **Relays:** every header field, including `senderSigningKey` and `refersTo`; payload size; `hopCount`; arrival times. Not the payload.
- **Recipients:** payloads sealed to their X25519 key.
- **Server:** headers, the signing key of each uploaded SOS (used to find a registered user), and registered contacts, which it decrypts only to build a notification. It cannot open payloads.

## Components and interfaces

**core/protocol**
- `EnvelopeHeader` and `Envelope` (`Model.kt`). `Envelope.signedBytes()` returns `SignedBytes.of(headerBytes, encryptedPayload)`. `hopCount` is outside it; `withHopCount` changes only that field.
- `HeaderCodec` and `EnvelopeCodec`: deterministic big-endian formats. `decodeOrNull` rejects truncation, trailing bytes and unknown codes.
- `EnvelopeValidator.validate(envelope, nowMillis)` returns `ValidationResult.Valid` or `Invalid(RejectionReason)`. Cheap checks run first, the signature last. `SignatureVerifier` must return `false`, never throw. `ProtocolLimits`: 16 KiB payload, 24 h TTL, 5 min clock skew, `maxHops` 1..16.
- `RegistrationMessage.bytes(challenge, signingKey, displayName, contacts)`: the bytes a device signs to register.

**core/crypto**
- `PayloadSealer.seal(plaintext, recipientPublicKeys, messageId)`, `openOrNull(sealed, recipient, messageId)`, `recipientKeyIds(sealed)`. Suite: DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, AES-256-GCM. The message id is bound as HPKE info, so a payload does not open under another id.
- `RecipientKeys.generate()`; `RecipientKeys.keyId(publicKey)` is the first 8 bytes of SHA-256.

**core/mesh**
- `EnvelopeFactory.sos`, `ack`, `sighting`, `checkinRequest`, `checkinResponse` sign through `MessageSigner`. Payloads must already be sealed. `ack` has an empty payload and is addressed to the SOS `originPseudonym`.
- `MeshNode.receive(envelopes, from, nowMillis)`: validate, then duplicate check, then rate limits, then store. Rejections are counted by reason name only (`ReceiveOutcome.rejected`).
- `MeshNode.applyAck` (private): every validly signed ACK is stored and carried. Only one signed by a key in `trustedRescuerKeys` cures the SOS, removes it from relays and adds `DeliveryState.RECEIVED_BY_RESCUER`.
- `MeshLimits`: 500 stored messages, 20 stored per origin pseudonym, 100 accepted per peer per hour. `enforceStorageCap` evicts expired first, then by type (SOS last), then lowest priority and oldest, never own unexpired messages. `keepFewestHops` keeps the copy with fewer hops when the same signed message comes back.

**app**
- `DeviceIdentity`: `signer`, `recipientKeys`, `currentPseudonym(nowMillis)` (8 random bytes per hour slot, in memory), `erase()`, `keysWereReset`. `AfterlightApp.onCreate` loads or creates the keys on a background thread at launch.
- `RescuerPairing` (`AppSettings.kt`): `code()`, `fingerprint()`, `parseOrNull(code)`. `AppSettings.rescuer` holds one rescuer; `AppSettings.people` holds up to three family pairings.
- `QrCodes.bitmap(text)` draws the QR with zxing. `QrCodes.scan(context, onResult)` uses the Google code scanner, which needs no camera permission.
- `RealModeScreen.kt`: `MyCodeCard` shows code, QR and fingerprint. `SetupPanel` shows "Check that the rescuer's screen shows <fingerprint>" for a valid code before "Save rescuer". `PeoplePanel` adds and removes family pairings. `RescuerPanel` makes a rescuer phone trust its own key. `RelayControls` starts and stops `RelayService`.
- `MeshRuntime`: `buildNode()` passes `settings.rescuer.signingKey` as the only trusted key, and `reloadTrust()` rebuilds the node after pairing changes. `createSos` seals before `MeshNode.originate`. `start()` advertises `AL-` plus six random characters. Sightings from passing phones need `sightingsConsent` and use `LocationFix.coarsened()` (grid of about 1.1 km).
- `ServerClient.register` signs `RegistrationMessage.bytes` over a fresh server challenge. `ServerClient.upload` posts envelopes.

**backend**
- `ProtocolConfig.envelopeValidator` uses `TinkSignatureVerifier` and the same `ProtocolLimits`. `SyncService.ingest` validates each item, inserts it once and calls `NewEnvelopeListener` in the same transaction.
- `UsersController` (`/api/v1/users/challenge`, `/api/v1/users`), `ChallengeService`, `RegistrationService`, `ContactCipher`, `JdbcUserStore`.
- `NotificationService.onNewEnvelope`: SOS only, sender found by `senderSigningKey`, one claim per SOS id, at most `dailyLimitPerUser` (default 5) per 24 h. `LoggingNotificationDispatcher` is the default; its `reachesPeople` is `false`.
- `RejectedRequestAdvice` answers rejected requests with field names and constraint codes, never values, and logs one line. `DashboardTokenInterceptor` guards `/api/v1/dashboard/**` with a bearer token.

## Data models

- **Header** (`HeaderCodec`): version, id (16 B), type, `originPseudonym` (1–32 B), `recipientKeyId` (1–32 B), `createdAtMillis`, `expiresAtMillis`, priority, `maxHops`, optional `refersTo` (16 B), `senderSigningKey` (32 B). All signed, all readable by relays.
- **Wire envelope** (`EnvelopeCodec`): magic `AL`, wire version, header (≤ 512 B), payload (framing cap 64 KiB), signature (≤ 128 B), `hopCount` (u8, not signed).
- **Signed bytes** (`SignedBytes`): the ASCII domain `AFTERLIGHT-ENVELOPE-V1`, then the length-prefixed header and payload.
- **Sealed payload** (`PayloadSealer`): version, count (1–4), then per recipient an 8-byte key id, a u16 length and the HPKE ciphertext. Plaintexts (`PayloadCodec`): `SosPayload`, `SightingPayload`, `CheckinRequestPayload` (with a 32-byte `replyKey`), `CheckinResponsePayload`.
- **Pairing code**: `AL1:` + Base64url(Ed25519 public key | X25519 public key). Fingerprint: first 4 bytes of SHA-256 over both keys, shown as `XX-XX-XX-XX`.
- **Device keys** (SharedPreferences `identity`): Ed25519 seed and X25519 private key stored as IV + AES-256-GCM ciphertext under the Keystore key named by `DeviceIdentity.WRAP_ALIAS`; X25519 public key in Base64.
- **Settings** (SharedPreferences `settings`): rescuer code, family pairings, family names and phone numbers, in plain app-private storage excluded from backups.
- **Mesh store** (`SqliteMessageStore`, plain SQLite `mesh.db`): envelopes in wire format, seen, cured and uploaded ids, delivery events.
- **Server** (Flyway `V1`–`V3`): `envelopes` (header, encrypted payload and signature, plus metadata columns), `users` (`signing_key`, `display_name_enc`), `contacts` (`name_enc`, `phone_enc`), `sos_notifications` (one row per SOS id), `outbox_events` (header bytes only). Encrypted values: 12-byte nonce + AES-256-GCM; associated data is the signing key plus the field name.
- **Registration**: challenge = issue time (8 B) + 16 random bytes + HMAC-SHA256, valid 5 minutes, not stored. The signed bytes start with `AFTERLIGHT-REGISTER-V1` and bind challenge, key, display name and every contact.

## Error handling

- The `decodeOrNull` functions and `PayloadSealer.openOrNull` return `null` on bad input instead of throwing. Property tests feed random bytes to `EnvelopeCodec`, `SessionCodec` (through `MeshSession`) and `PayloadSealer`.
- A rejected envelope is dropped and counted by `RejectionReason` or `MeshRejection.RATE_LIMITED`. Its content is never recorded.
- `MeshNode.originate` throws on an invalid own message. `MeshRuntime` catches failures (`launchSafe`, `guarded`) and shows a `RuntimeProblem` code or an event line with the exception class name only.
- Unreadable wrapped keys: `DeviceIdentity.recover()` deletes them, creates new keys and sets `keysWereReset`; the UI shows `problem_keys_reset`, which asks the user to pair again.
- Backend: `SyncService` answers per item (`ACCEPTED`, `DUPLICATE`, or `REJECTED` with a reason). A failing listener rolls back the insert, so the phone retries. Registration maps outcomes to 200, 401 or 400. `server.error.include-message` and `include-stacktrace` are `never`. A dispatcher exception marks the notification `FAILED`.

### Known weaknesses (from QA, `docs/PENDIENTES_QA.md`)

- Deduplication uses the message id only. A validly signed forgery that reuses a real SOS id and arrives first makes a node drop the real SOS as a duplicate.
- Hop-level receipts (`MeshNode.onReceipts`) are not authenticated, so a connected peer can move an own message to `RECEIVED_BY_NODE`.
- Every Nearby connection is accepted, with no cap. The per-peer limit is keyed by the advertised name the peer chooses and resets when `MeshNode` is rebuilt.
- `EnvelopeFactory.sos` always sets `Priority.HIGH`, so fake SOS compete with real ones for storage, oldest evicted first.
- Server: no TLS of its own, no rate limits, no request body cap, no lockout after wrong dashboard tokens, and the dashboard API also answers on the backend port (QA RISK B11, D5, D8, F1, F2).

## Testing strategy

The tests were not re-run for this document. The latest recorded runs are in `docs/PENDIENTES_QA.md` and `scripts/qa/README.md`.

| Tests (path) | Runs on | What they prove |
|---|---|---|
| `EnvelopeValidatorTest` (`core/protocol/src/test/kotlin/app/afterlight/protocol/`) | JVM | Any flipped bit in header, payload or signature is rejected; `hopCount` is outside the signature; hop, TTL, expiry, clock-skew, size, version, reference and wrong-key rules. |
| `HeaderCodecTest`, `EnvelopeCodecTest`, `PayloadCodecTest` (same folder) | JVM | Round trips and determinism; truncation, trailing bytes and unknown codes are rejected; random bytes never crash the envelope decoder. |
| `PayloadSealerTest` (`core/crypto/src/test/kotlin/app/afterlight/crypto/`) | JVM | Listed recipients open; a non-recipient cannot; a payload moved to another id, or with any flipped byte, does not open; 1–4 recipients; `toString` hides the private key. |
| `MeshNodeTest`, `SightingAndLimitsTest`, `CheckinAndHopsTest`, `MeshSessionTest` (`core/mesh/src/test/kotlin/app/afterlight/mesh/`) | JVM | Tampered envelopes are not stored; untrusted ACKs change nothing; trusted ACKs stop forwarding; per-origin, per-peer and storage limits; a passenger cannot read a carried SOS; inflated `hopCount` is undone; random session frames never crash. |
| `DataLayerTest`, `HealthAndQrTest`, `AppFlowTest` (`app/src/androidTest/kotlin/app/afterlight/rescue/`) | Emulator | Wrapped keys persist, are erased, and are recreated when corrupted; the device key opens payloads sealed to it; the engine over real SQLite with a trusted ACK; pairing code and QR round trip with equal fingerprints; the fingerprint is on screen. |
| `RegistrationAndNotificationTest`, `SyncServiceTest`, `RejectedRequestAdviceTest`, `NotificationDispatcherTest` (`backend/src/test/kotlin/app/afterlight/backend/`) | JVM | Signed-challenge registration; contacts encrypted and bound to user and field; notifications only for registered keys, once, within the daily limit; tampered uploads rejected; rejected values kept out of logs; the log dispatcher reports that nobody is contacted. |
| `UsersIntegrationTest`, `RejectedRequestTest`, `SyncControllerTest`, `SyncIntegrationTest` | Docker (Testcontainers) | Over HTTP and real PostgreSQL: one alert for three uploads of one SOS, no phone number in clear in `contacts`, 401 for another key's signature, rejected values absent from body and log. |
| `LiveStackTest` | Docker stack | An ACK signed by an unregistered key marks the SOS as acknowledged on the dashboard. |
| `scripts/qa/api-checks.ps1`, `scripts/check-guardrails.ps1` | Docker stack, source scan | 41 black-box API checks, including the RISK items above; a pattern scan of `app` and `core` (not `backend`) for sensitive logging, secrets and health claims. |

Not verified:

- Anything between real phones: Nearby links, advertised names over the air, camera QR scanning, and whether the Google code scanner works offline. `docs/battery-test-matrix.md` has no results.
- `DeviceIdentity.currentPseudonym`, backup exclusion and the stored form of wrapped keys have no test.
- No test runs the SOS flow with location or notifications denied. `AppFlowTest` grants them; it does not grant SMS or calls.
- Server ACK signer checks, rate limits and TLS do not exist, so nothing tests them.

## Requirement coverage

| ID | Status | Evidence |
|---|---|---|
| R1.1 | Done, tested | `DeviceIdentity.loadOrCreate`, `AfterlightApp.onCreate`; `DataLayerTest.keysPersistAcrossInstancesAndSignVerifiably` |
| R1.2 | Done, code only | `DeviceIdentity.store`, `unwrapStored`, `wrapKey`; no test checks the stored form or that keys never leave the device |
| R1.3 | Done, code only | `app/src/main/AndroidManifest.xml` (`allowBackup`, `fullBackupContent`), `app/src/main/res/xml/data_extraction_rules.xml` |
| R2.1 | Needs real phones | `QrCodes.bitmap`, `QrCodes.scan`, `RescuerPairing.parseOrNull`, `SetupPanel`; `HealthAndQrTest.pairingQrDecodesToTheExactCode`, `DataLayerTest.pairingCodeRoundTripsAndRejectsGarbage`. Offline camera scan not verified |
| R2.2 | Done, tested | `RescuerPairing.fingerprint`, `MyCodeCard`, `setup_pairing_check`; `HealthAndQrTest.pairingQrDecodesToTheExactCode`, `AppFlowTest.peopleSectionShowsMyCodeAsQr` |
| R2.3 | Partial | `PeoplePanel` removes family pairings. No action removes only the rescuer pairing. No test |
| R3.1 | Done, tested | `PayloadSealerTest` ("a relay that is not a recipient cannot open it"), `SightingAndLimitsTest` (metro scenario). The call in `MeshRuntime.createSos` is code only |
| R3.2, mesh envelopes | Done, code only | `HeaderCodec` has no location, note or contact field; that content exists only inside `PayloadSealer` output |
| R3.2, registration upload | Partial | Release builds allow HTTPS only (`res/xml/network_security_config.xml`); debug builds allow HTTP; the backend has no TLS of its own (QA RISK D5) |
| R3.3 | Not done | `SosPayload` has no reply key; `EnvelopeFactory.ack` sends `ByteArray(0)` |
| R4.1 | Done, tested | `EnvelopeFactory.build`, `SignedBytes.of`; `EnvelopeValidatorTest` ("altering any single bit ... is always rejected") |
| R4.2 | Done, tested | `MeshNode.receive`, `SyncService.ingest`; `MeshNodeTest` ("a tampered envelope is rejected and not stored"), `SyncServiceTest` ("tampered signature is rejected ...") |
| R4.3, phones | Done, tested | `MeshNode.applyAck`, `MeshRuntime.buildNode`; `MeshNodeTest` ("an ACK from an untrusted key is carried but neither cures the SOS nor confirms delivery"), `DataLayerTest.meshOverRealSqliteSurvivesRestartAndStillDeduplicates` |
| R4.3, server | Not done | `SyncService` stores any validly signed ACK and `DashboardQueries` counts it; `LiveStackTest` |
| R4.2–R4.3 over Nearby | Needs real phones | `MeshRuntime.onFrame` and `MeshSession` over Nearby never ran between phones; `docs/battery-test-matrix.md` is empty |
| R4.4 | Done, tested | `Envelope.signedBytes`, `EnvelopeCodec`; `EnvelopeValidatorTest` ("hopCount is outside the signature ..."), `CheckinAndHopsTest` |
| R5.1 | Partial | `DeviceIdentity.currentPseudonym`, `MeshRuntime.start`; no test; the name stays fixed while the relay runs; `senderSigningKey` is stable in every header |
| R5.2 | Done, tested | No Android logging in `app/src/main`; `RejectedRequestTest`, `RejectedRequestAdviceTest`, `PayloadSealerTest` (`toString`), `RegistrationAndNotificationTest` ("alerts and contacts never print personal data"); `scripts/check-guardrails.ps1` |
| R5.3 | Partial | `RelayControls` has a "Turn on relay" button but no consent text; `CitizenPanel` starts the relay when SOS is pressed; no test |
| R5.4 | Partial | Manifest comments give the reason for most permissions; `MeshPermissions.optionalMissing`; `READ_STEPS` is requested but `HealthReader.stepsSince` has no caller; `AppFlowTest` runs without SMS and call permissions |
| R6.1, phones | Done, tested | `MeshNode.receive`, `MeshLimits`; `MeshNodeTest` ("per-origin rate limit ..."), `SightingAndLimitsTest` ("one peer cannot flood a node by rotating origin pseudonyms") |
| R6.2, phones | Done, tested | `ProtocolLimits`, `MeshNode.enforceStorageCap`; `EnvelopeValidatorTest`, `MeshNodeTest` (storage cap), `SightingAndLimitsTest` (sighting flood) |
| R6.3 | Done, tested | `MeshNode.receive` applies limits whatever the priority; the rate-limited floods in `MeshNodeTest` ("per-origin rate limit ...") and `SightingAndLimitsTest` ("one peer cannot flood ...") are `HIGH` SOS |
| R6.1–R6.2, server | Partial | Same `ProtocolLimits` via `ProtocolConfig`; `SyncRequest` max 100; `EnvelopeDto` size caps. No rate limit, body cap or per-key storage cap (QA RISK B11, F1, F2) |
| R7.1 | Partial | Only `docs/ANALISIS_Y_ARQUITECTURA.md` §5.2 and §6.1 (Spanish planning notes), which omit `senderSigningKey`; no `docs/limitations.md` |
| R7.2 | Partial | Only `docs/ANALISIS_Y_ARQUITECTURA.md` §6.2 |
| R7.3 | Done, code only | `README.md` lines 5 and 7; `real_emergency_priority` in `app/src/main/res/values/strings.xml` |
| R8.1 | Done, tested | `ChallengeService`, `RegistrationService`; `RegistrationAndNotificationTest`, `UsersIntegrationTest` |
| R8.2 | Done, tested | `ContactCipher`; `RegistrationAndNotificationTest` ("contact data is stored encrypted ..."), `UsersIntegrationTest`, `RejectedRequestTest` |
| R8.3 | Partial | Filter done: `NotificationService.onNewEnvelope`, `RegistrationAndNotificationTest` ("an unregistered key gets no notification"). Delivery: only `LoggingNotificationDispatcher` (`NotificationDispatcherTest`) |
| R8.4 | Done, tested | `NotificationService` daily limit; `RegistrationAndNotificationTest` ("the daily limit stops notification floods from one user") |
| R8.5 | Done, code only | `setup_server_hint` in `strings.xml`, shown by `SetupPanel` |

## Deviations from the requirements

- **R1.2.** The private keys are not Keystore keys. `DeviceIdentity` creates them with Tink and stores them wrapped by a non-exportable AES-256-GCM Keystore key. Its KDoc says Android Keystore does not offer Ed25519/X25519 on every supported version. The keys are in process memory while in use.
- **R2.1.** Scanning uses the Google code scanner from Play services. `QrCode.kt` says its module may have to download once, which needs Internet; pasting or sharing the `AL1:` text is the offline path.
- **R2.3.** Only family pairings have "Remove". The rescuer pairing is replaced by saving another code, or erased with "Erase all data and keys" (`MeshRuntime.eraseAll`).
- **R3.1.** Without a paired rescuer, the SOS is sealed to the device's own key and to paired people, and the citizen screen shows `real_no_rescuer_warning`. A comment in `createSos` says why: the SOS still travels and still triggers server notifications.
- **R3.3.** ACKs are signed but not encrypted: the payload is empty and the SOS id is in the clear `refersTo`. A reply key exists only in `CheckinRequestPayload`.
- **R4.3.** Relays carry untrusted ACKs; only the effect is limited to trusted ones (`MeshNode` KDoc, "vaccine"). The trusted set holds one key, the paired rescuer's.
- **R5.1.** The advertised name changes only when the relay starts. Every header carries `senderSigningKey`, the device's long-lived public key, so relays can link a device's messages despite the pseudonym. The validator verifies against it and the backend finds registered users by it.
- **R5.3.** Turning the relay on is a button, not a consent prompt, and pressing SOS turns it on.
- **R6.1.** The per-origin limit counts stored messages, not messages per time window. The per-peer limit is kept in memory only. The `MeshLimits` KDoc says why it exists: origin pseudonyms are easy to rotate, peers less so.
- **R6.2.** The storage cap counts messages (500), not bytes. Eviction ranks by type before priority; the `enforceStorageCap` KDoc says this stops a flood of other messages from pushing out an SOS.
- **R8.3.** No provider sends SMS or push. The `setup_server_hint` text says the server notifies contacts, which is not true with `LoggingNotificationDispatcher`.
- **R8.5.** No separate onboarding screen exists. The statement is in Setup, under the server field.
