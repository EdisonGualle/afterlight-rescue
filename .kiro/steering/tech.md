---
inclusion: always
---

# Technology stack and rules

Pin every version in `gradle/libs.versions.toml`. Check the latest stable release when adding a dependency; do not copy version numbers from memory.

| Area | Choice |
|---|---|
| Language / UI | Kotlin, Jetpack Compose, Material 3 |
| Architecture | Clean-ish layers, MVVM, unidirectional state (`StateFlow`) |
| Async | Kotlin Coroutines and Flow |
| Local storage | Room (SQLite) |
| Transport | Google Nearby Connections (`P2P_CLUSTER`) behind a `MeshTransport` interface |
| Crypto | Google Tink (HPKE, Ed25519) with keys wrapped by Android Keystore |
| Serialization | kotlinx.serialization |
| Health data | Health Connect (steps only, read-only) |
| Tests | JUnit, Kotest (property-based), Turbine, MockK |
| Backend (P2) | Spring Boot 4 (Kotlin, Java 21), Spring MVC, JDBC (`JdbcClient`), Flyway, PostgreSQL 17, Testcontainers; runs with Docker Compose |
| Build | Gradle wrapper 9.7.1, version catalog `gradle/libs.versions.toml` |

## Hard rules
- `core/domain`, `core/protocol` and `core/mesh` are pure Kotlin/JVM. No `android.*` imports. This keeps them testable without a device.
- Nearby Connections is only referenced inside `core/network`. The mesh engine talks to the `MeshTransport` interface so tests can use a fake transport.
- Compose screens never touch Room or Nearby directly. They go through ViewModels and use cases.
- No function on the P0 path may depend on network access or a server.
- Prefer the simplest design that satisfies the requirement. No speculative abstractions.
- Docker does not emulate Bluetooth or Nearby. Anything transport-related is verified on physical phones.
- `core/protocol` compiles to Java 17 bytecode so Android can consume it. The backend uses Java 21.
- The backend reuses `:core:protocol` for decoding and validation. Never re-implement the envelope format in the backend.
- The backend stores envelopes but cannot read encrypted payloads. It never logs payloads, keys or coordinates.
- Docker services are defined only in `docker/compose.yaml` (project name `afterlight`). Do not start ad-hoc `docker run` containers.
- Fast unit tests run with `gradlew test`. Tests tagged `integration` need Docker and run with `gradlew :backend:integrationTest`.
