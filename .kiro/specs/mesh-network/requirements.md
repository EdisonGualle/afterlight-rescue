# Requirements: mesh-network

## Introduction
Store-carry-forward message exchange between nearby Android devices without Internet. The engine is pure Kotlin and talks to hardware through a `MeshTransport` interface. The Nearby Connections implementation lives in `core/network`.

## Glossary
- **Envelope**: signed message container (header, encrypted payload, signature) plus mutable transit data (`hopCount`).
- **Inventory**: list of message IDs and expiry times a node currently holds.
- **Peer**: a nearby device reachable through the transport.
- **Outbox**: persisted set of messages a node still carries for forwarding.

## Requirements

### R1. Persist before sending
**User story:** As a citizen, I want my message saved immediately, so that it is not lost if no one is nearby.

1. WHEN a message is created, THE System SHALL persist it before attempting any transmission.
2. WHILE no peer is reachable, THE System SHALL keep the message in the outbox until it expires.
3. WHEN the app process or the device restarts, THE System SHALL restore the outbox and resume forwarding.

### R2. Peer discovery and connection
**User story:** As a relay node, I want to find and connect to nearby nodes automatically, so that messages can hop between devices.

1. WHILE the relay service is active, THE System SHALL advertise and discover using one shared service ID.
2. WHEN a new peer is discovered, THE System SHALL connect, run one synchronization session, and disconnect.
3. WHEN both devices try to connect to each other at the same time, THE System SHALL keep exactly one connection using a deterministic tie-break.
4. IF connections to the same peer fail repeatedly, THEN THE System SHALL apply exponential backoff before retrying.
5. THE System SHALL limit simultaneous connections to a configured maximum and queue the rest.

### R3. Inventory-based synchronization
**User story:** As a relay node, I want to transfer only what the other side lacks, so that bandwidth and battery are not wasted.

1. WHEN a session starts, THE System SHALL exchange protocol version, role and inventory.
2. THE System SHALL request and send only messages that the other side does not hold.
3. THE System SHALL send ACK messages and high-priority messages before others.
4. THE System SHALL NOT send a message back to the peer it came from.
5. IF a session is interrupted, THEN THE System SHALL leave stored state consistent and continue at the next encounter.

### R4. Deduplication, expiry and hop limit
**User story:** As a relay node, I want to avoid loops and stale data, so that the network stays healthy.

1. WHEN a message ID has already been seen, THE System SHALL ignore the message.
2. WHEN a message is past `expiresAt`, THE System SHALL NOT store or forward it and SHALL purge it.
3. WHEN forwarding a message, THE System SHALL increment `hopCount`.
4. IF `hopCount` is not less than `maxHops`, THEN THE System SHALL NOT forward the message.
5. IF `expiresAt` minus `createdAt` exceeds the maximum allowed TTL, THEN THE System SHALL reject the message.

### R5. Storage limits and abuse resistance
1. THE System SHALL enforce maximum message size, maximum stored messages and a per-origin rate limit.
2. WHEN storage is full, THE System SHALL evict expired messages first, then the lowest-priority oldest messages, and SHALL NOT evict the device's own unexpired messages.
3. IF a message fails any acceptance check, THEN THE System SHALL drop it and record only the rejection reason.

### R6. Delivery states
1. WHEN a neighbour acknowledges storing a message, THE System SHALL set the state to `RECEIVED_BY_NODE`.
2. WHEN a valid signed rescuer ACK arrives, THE System SHALL set the state to `RECEIVED_BY_RESCUER`.
3. THE System SHALL NOT display "delivered" for any state other than `RECEIVED_BY_RESCUER`.
4. WHEN `expiresAt` passes without a rescuer ACK, THE System SHALL set the state to `EXPIRED`.

### R7. Transport abstraction and testability
1. THE System SHALL access the radio only through the `MeshTransport` interface.
2. THE System SHALL provide a `FakeMeshTransport` that simulates N nodes and encounters in JVM tests.

### R8. Background operation
1. WHILE the relay is enabled, THE System SHALL run as a foreground service with a visible notification.
2. WHEN required permissions, Bluetooth or location services are missing, THE System SHALL report which is missing and how to fix it.
3. THE System SHALL record results of screen-locked, background, battery-saver and reboot scenarios in `docs/battery-test-matrix.md`.

## Candidate correctness properties (for the design phase)
- Idempotence: receiving a message N times equals receiving it once.
- `hopCount <= maxHops` always.
- No expired message is ever forwarded.
- Convergence of unexpired messages across a connected random encounter graph.
- Altering any signed byte causes rejection.
