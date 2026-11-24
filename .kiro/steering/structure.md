---
inclusion: always
---

# Repository structure

```
afterlight-rescue/
├── .kiro/                specs, steering, hooks, skills (public, part of the submission)
├── app/                  Application, Hilt wiring, manifest, foreground service, navigation
├── core/
│   ├── domain/           [JVM] models, use cases, ports (interfaces)
│   ├── protocol/         [JVM] envelope, message types, codec, test vectors
│   ├── mesh/             [JVM] inventory sync, dedupe, TTL, hop limit, outbox, delivery states
│   ├── security/         Tink keys, signatures, HPKE, QR pairing
│   ├── database/         Room entities, DAOs, migrations
│   ├── network/          Nearby implementation of MeshTransport
│   ├── location/         location without Internet
│   ├── health/           Health Connect reader
│   └── designsystem/     theme and accessible components
├── feature/              onboarding, sos, lifesignal, wearable, rescue, settings
├── backend/              [P2] Spring Boot sync server, Gradle module :backend, Dockerfile
├── web/                  [P2] coordination panel, created only after the offline demo works
├── docker/               compose.yaml and .env.example (real .env is git-ignored)
├── scripts/              hook and CI helper scripts
├── docs/                 architecture, limitations, battery test matrix, Kiro workflow
└── README.md  LICENSE
```

## Conventions
- Package root: `app.afterlight`. One module per folder above, named `:core:mesh`, `:feature:sos`, etc.
- Code, comments, commit messages and README are in English. Internal planning notes in `docs/` may be Spanish.
- A feature module may depend on `core/*` but never on another `feature/*` module.
- Tests live next to the module they test (`src/test`, `src/androidTest`).
- Never add `.kiro/` to `.gitignore`.
