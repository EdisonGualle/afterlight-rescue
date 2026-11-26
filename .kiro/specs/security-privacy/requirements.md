# Requirements: security-privacy

## Introduction
Authenticity, confidentiality and abuse resistance for messages that travel through untrusted third-party phones, without any server.

## Glossary
- **Pairing**: out-of-band exchange of a rescuer's public keys via QR code.
- **Trusted key**: a rescuer key stored locally after pairing.
- **Pseudonym**: short-lived random identifier used instead of a stable identity.

## Requirements

### R1. Key management
1. WHEN the app starts for the first time, THE System SHALL generate a signing key pair for the device.
2. THE System SHALL protect private keys with Android Keystore and SHALL NOT export them.
3. THE System SHALL exclude keys and databases from backups.

### R2. Pairing
**User story:** As a citizen, I want to pair with a rescuer by scanning a QR code, so that only that rescuer can read my SOS.

1. WHEN a rescuer displays their pairing QR code, THE System SHALL let a citizen scan it offline and store the public keys as a trusted key.
2. THE System SHALL show a short key fingerprint to both users so they can compare it visually.
3. THE System SHALL allow the user to remove a trusted key.

### R3. Confidentiality
1. THE System SHALL encrypt every SOS payload to the recipient's public key before it leaves the device.
2. THE System SHALL NOT expose location, note or contact data in any unencrypted field.
3. THE System SHALL include a one-time reply key in the encrypted payload so the rescuer can encrypt an ACK back.

### R4. Authenticity and integrity
1. THE System SHALL sign the immutable header and encrypted payload of every message.
2. WHEN a message is received, THE System SHALL verify the signature before storing or forwarding it.
3. THE System SHALL accept an ACK only if its signature matches a trusted key.
4. THE System SHALL keep `hopCount` outside the signed bytes and `maxHops` and `expiresAt` inside them.

### R5. Privacy
1. THE System SHALL use rotating pseudonyms in advertising names and in `originPseudonym`.
2. THE System SHALL NOT write coordinates, payloads, keys or plaintext to logs.
3. WHEN the user enables the relay role, THE System SHALL ask for explicit consent.
4. THE System SHALL request only the permissions it uses and SHALL function when optional ones are denied.

### R6. Abuse resistance
1. THE System SHALL rate-limit accepted messages per origin pseudonym and per peer.
2. THE System SHALL bound message size, TTL and total storage.
3. THE System SHALL treat the declared priority as untrusted and SHALL NOT let it bypass rate limits.

### R8. Server registration and contacts
1. WHEN a user registers, THE System SHALL require a signature over a server challenge with the key being registered, so nobody can register someone else's key.
2. THE System SHALL encrypt contact phone numbers at rest on the server and SHALL NOT log them.
3. THE System SHALL send notifications only for SOS messages signed by a registered key.
4. THE System SHALL limit the number of notifications per user per day.
5. THE onboarding SHALL state that the server learns which registered user sent each uploaded SOS.
### R7. Honest limits
1. THE documentation SHALL state that metadata (timing, size, recipient key ID) is visible to relays.
2. THE documentation SHALL state that identity keys do not rotate in the MVP.
3. THE documentation SHALL state that the project is an experimental prototype and not a certified rescue system.
