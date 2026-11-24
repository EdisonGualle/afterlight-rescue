---
inclusion: fileMatch
fileMatchPattern: ["**/src/test/**", "**/*Test.kt", "**/*Properties.kt", "core/mesh/**", "core/protocol/**", "feature/lifesignal/**"]
---

# Testing rules

- Mesh, protocol and LifeSignal logic is pure Kotlin and must be covered without a device.
- Prefer property-based tests (Kotest) for invariants. Required properties:
  - Receiving the same message any number of times leaves the same stored state (idempotence).
  - `hopCount` never exceeds `maxHops` after any sequence of forwards.
  - A message past `expiresAt` is never forwarded and is eventually purged.
  - Inventory sync converges: after enough encounters in a connected random graph, every node holds the same unexpired messages.
  - A message whose signed bytes are altered is always rejected.
  - A wellbeing state is never "confirmed" without an explicit user confirmation.
- Use `FakeMeshTransport` to simulate N nodes and random encounters. This is how multi-hop A to B to C is proven without hardware.
- Each row of the LifeSignal rules table has at least one example test.
- Keep tests fast. These tests run from Kiro hooks on every relevant save.
- Transport and background-execution behaviour is verified on physical phones and recorded in `docs/battery-test-matrix.md`. Do not claim it works from emulator or fake-transport results.
- Do not mock the thing under test. Mock only the platform edges (clock, transport, storage when needed).
