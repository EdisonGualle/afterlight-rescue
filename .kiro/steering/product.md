---
inclusion: always
---

# Product: AFTERLIGHT RESCUE (LifeSignal Mesh)

Experimental, complementary emergency prototype for Kiroween 2026 (Frankenstein category). It is not a certified rescue system and never replaces calling emergency services or the operating system's native SOS.

## What it does
An Android phone stores an SOS request locally and hands it to nearby phones when they come into range. Those phones store and forward it (store-carry-forward) until it reaches a rescuer node. No Internet, cellular coverage or central server is required for the core flow.

## Roles (one app, one codebase)
- Citizen: creates SOS, answers wellbeing checks.
- Relay node: stores and forwards encrypted messages. Every installed device acts as a relay.
- Rescuer: receives, decrypts and acknowledges authorised SOS messages.

## Delivery states (never claim more than the state proves)
1. `SAVED`: persisted on the origin device.
2. `RECEIVED_BY_NODE`: a neighbouring device confirmed it stored the message (hop-level acknowledgement only).
3. `RECEIVED_BY_RESCUER`: a signed ACK from a paired rescuer key came back.
4. `EXPIRED`: past its expiry time.

## Priorities
- P0: mesh engine, SOS, local storage, security, rescuer view.
- P1: LifeSignal wellbeing rules and Health Connect steps.
- P2: backend sync (a minimal Spring Boot server already exists by team decision), web panel, AI summaries, iOS/watchOS. Do not add P2 features until the offline phone demo works.

## Non-goals
No interception of the hardware power-button SOS gesture. No diagnosis. No delivery guarantee. No coverage promise under rubble or concrete. Honest limitations are documented in `docs/limitations.md`.

## Decisive demo
Three physical Android phones with no Internet: A creates an SOS, B receives and stores it, B hands it to rescuer C when in range, and A eventually shows `RECEIVED_BY_RESCUER`.
