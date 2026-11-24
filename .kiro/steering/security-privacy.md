---
inclusion: fileMatch
fileMatchPattern: ["core/security/**", "core/protocol/**", "core/mesh/**", "core/network/**", "**/AndroidManifest.xml"]
---

# Security and privacy rules

- Intermediate nodes never read message content. Sensitive fields (location, note, contact) live in `encryptedPayload`, encrypted with HPKE to the paired rescuer public key.
- Sign the immutable header plus the encrypted payload with Ed25519. `hopCount` is mutable transit data and must stay outside the signed bytes. `maxHops` and `expiresAt` are inside the signed bytes.
- A node verifies signature, expiry, hop limit, size and duplicate status before storing or forwarding. Failing any check drops the message and records only the reason, never the content.
- ACK messages are accepted only if signed by a key in `trusted_keys`.
- Use rotating pseudonyms in advertising names and in the message `originPseudonym`. Never advertise a stable identifier or a real name.
- Enforce rate limits per origin and per peer, a maximum message size, a maximum TTL, and a storage cap with eviction (expired first, then lowest priority and oldest; never evict own unexpired messages).
- Do not log coordinates, payloads, keys or plaintext. Debug logging of message IDs and states is allowed in debug builds only.
- No secrets, keystores or tokens in the repository. Release signing keys go in CI secrets.
- `android:allowBackup="false"`. Components are not exported unless required, and every exported one is justified in a code comment.
- Request only the permissions in use, with a rationale screen. The app must still work when optional permissions (location, Health Connect) are denied.
- The relay role requires explicit user consent because it stores third-party encrypted data and uses battery.
