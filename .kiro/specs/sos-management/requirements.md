# Requirements: sos-management

## Introduction
Lifecycle of an AFTERLIGHT SOS from creation on a citizen device to acknowledgement by a rescuer, and the rescuer view. The official emergency number and the system SOS gesture are never intercepted or replaced.

## Glossary
- **SOS**: message of type `SOS` with an encrypted payload for the rescuer.
- **Rescuer node**: a device paired with a rescuer key pair that can decrypt SOS messages.
- **ACK**: signed message from the rescuer confirming receipt.

## Requirements

### R1. Create an SOS
**User story:** As a citizen, I want to send a request for help with one deliberate action, so that I can ask for help quickly and avoid accidental alerts.

1. WHEN the user presses the SOS button, THE System SHALL show a short cancellable countdown with haptic feedback.
2. WHEN the countdown ends, THE System SHALL create and persist the SOS with the best available location, its accuracy and its age.
3. IF no location is available, THEN THE System SHALL create the SOS marked "location unavailable".
4. WHEN the user already has an active SOS, THE System SHALL replace it instead of accumulating duplicates.
5. THE System SHALL display that official emergency calls remain available and take priority.

### R2. Delivery status for the citizen
1. THE System SHALL show a timeline with `SAVED`, `RECEIVED_BY_NODE` and `RECEIVED_BY_RESCUER`, each with its time.
2. IF no peer has been reached, THEN THE System SHALL state that delivery is not guaranteed.
3. WHEN the SOS expires, THE System SHALL show it as expired and offer to send a new one.

### R3. Rescuer reception
**User story:** As a rescuer, I want to see and acknowledge SOS messages addressed to my key, so that people know help is aware.

1. WHEN a message addressed to the rescuer's key arrives, THE System SHALL verify it, decrypt it and list it.
2. THE System SHALL show for each SOS: priority, received time, created time, location with accuracy and age, and the hop count.
3. WHEN the rescuer confirms receipt, THE System SHALL create a signed ACK and place it in the outbox.
4. THE System SHALL record the local time at which the rescuer device received each SOS.

### R4. Persistence
1. WHEN the app is closed or the device restarts, THE System SHALL keep all SOS messages and their states.
2. THE System SHALL allow the user to erase all local data and keys from settings.

### R5. Consent and permissions
1. WHEN the user first enables the relay role, THE System SHALL explain storage and battery use and ask for consent.
2. THE System SHALL work without location permission, sending an SOS with no coordinates.

### R6. Demo and diagnostics
1. THE System SHALL provide a debug screen listing neighbours, outbox contents and recent events.
2. THE System SHALL provide a clearly labelled demo mode for recording the presentation.
3. THE System SHALL provide a simulation screen that runs three virtual nodes on one device using the fake transport, so evaluators without three phones can watch a message hop from A to B to C with its delivery states and times.
4. THE System SHALL label every simulation screen as "Simulation" so it cannot be mistaken for a real delivery.
