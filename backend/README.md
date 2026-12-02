# AFTERLIGHT backend (optional sync server)

When a phone regains Internet access, it can upload the envelopes it carries. The server verifies and stores them using the same `:core:protocol` module as the app. It cannot read encrypted payloads (location, notes, contact data).

The offline mesh does **not** depend on this server.

## Run with Docker

```bash
cp docker/.env.example docker/.env   # then set a strong POSTGRES_PASSWORD
docker compose -f docker/compose.yaml up -d --build --wait
curl http://127.0.0.1:8180/actuator/health
```

Stop: `docker compose -f docker/compose.yaml down` (add `-v` to also delete the database volume).

The API is bound to `127.0.0.1` only. The database is not published to the host.

## API

`POST /api/v1/sync/messages`

```json
{
  "envelopes": [
    { "headerBytes": "<base64>", "encryptedPayload": "<base64>", "signature": "<base64>", "hopCount": 0 }
  ]
}
```

Response, one result per envelope in request order:

```json
{ "results": [ { "index": 0, "messageId": "uuid", "status": "ACCEPTED" } ] }
```

| Status | Meaning |
|---|---|
| `ACCEPTED` | Valid and stored for the first time |
| `DUPLICATE` | Valid, already stored. Uploading again is safe (idempotent) |
| `REJECTED` | Failed a check; `reason` names it (for example `INVALID_SIGNATURE`, `EXPIRED`) |

Invalid request bodies (empty batch, more than 100 envelopes, unknown fields, out-of-range values) return HTTP 400. The error body names each failed field and check, for example `{"field":"envelopes[0].hopCount","code":"Max"}`, but never the rejected value. The backend log gets one line with the same information.

`GET /actuator/health` is the only management endpoint exposed.

## Tests

```bash
./gradlew test                       # fast unit and property tests, no Docker
./gradlew :backend:integrationTest   # real PostgreSQL through Testcontainers (needs Docker)
```

## Not done yet (known limits)

- No authentication: any device may upload. Signatures prove integrity, not that the sender is a real person.
- No rate limiting per origin or per client yet.
- No read API or web panel yet.
