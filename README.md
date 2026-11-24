# AFTERLIGHT RESCUE

**When the network dies, the signal doesn't.**

AFTERLIGHT RESCUE is an experimental Android prototype that carries an SOS from phone to phone without Internet, cellular coverage or a central server. Each phone stores the encrypted request and hands it to the next phone it meets (store-carry-forward), until it reaches a paired rescuer. Built for the Kiroween 2026 hackathon, Frankenstein category.

> **Not a certified rescue system.** It complements, and never replaces, calling emergency services or your phone's built-in emergency SOS. Delivery is not guaranteed.

## Status

Work in progress (started 2026-11-23).

| Part | State |
|---|---|
| `core/protocol`: signed envelope format and acceptance rules | Done, property-tested |
| `backend`: optional sync server (Spring Boot + PostgreSQL in Docker) | Minimal version done |
| `app`: Android app with the offline mesh | In progress |

## Repository layout

| Path | Contents |
|---|---|
| `.kiro/` | Kiro specs, steering, hooks and a custom review agent |
| `core/protocol/` | Pure Kotlin module shared by the app and the backend |
| `backend/` | Optional sync server, see [backend/README.md](backend/README.md) |
| `docker/` | Docker Compose stack for the backend |
| `docs/` | Planning and analysis notes (mostly in Spanish) |

## Build and test

Requirements: JDK 17 or newer (Android Studio's bundled JDK works) and Docker for integration tests.

```bash
./gradlew test                       # unit and property-based tests, no Docker needed
./gradlew :backend:integrationTest   # integration tests against a real PostgreSQL (Docker)
```

## Third-party software

Built on standard open-source libraries (Kotlin, Spring Boot, Google Tink, Kotest, PostgreSQL, Flyway, Testcontainers). No code from projects started before the hackathon submission period is included.

## License

[Apache License 2.0](LICENSE)
