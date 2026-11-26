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

### R7. Emergency contacts
**User story:** As a citizen, I want my family and a rescuer to be warned automatically, so that someone who will act learns about my SOS.
1. THE System SHALL keep a list of emergency contacts in which the rescuer is always present and cannot be removed.
2. WHEN the user adds a family contact, THE System SHALL use the Android contact picker and SHALL NOT read the whole address book.
3. THE System SHALL register the user's public signing key and contacts with the server only after explicit consent.
### R8. Notification paths
1. WHEN an SOS is created, THE System SHALL always queue it for the mesh, whatever the connectivity.
2. WHEN the person's own phone has a cellular signal, THE System SHALL send an SMS to each family contact with a fixed template that contains no health data.
3. WHEN the countdown of an automatic SOS ends without an answer and a cellular signal exists, THE System SHALL call the first family contact after the SMS was sent.
4. THE System SHALL offer a "Call 911" button that opens the dialer with the number filled in and SHALL NOT place emergency calls automatically.
5. WHEN any phone carrying the SOS gains Internet, THE System SHALL upload it to the server without user action.
6. WHEN the server accepts an SOS for the first time, THE System SHALL notify the owner's contacts exactly once, even if many phones upload the same SOS.
7. THE System SHALL show the user a log of which paths were used and when.
### R9. Two modes
1. THE System SHALL let the user choose between Simulation mode and Real mode.
2. WHILE in Simulation mode, THE System SHALL run the full flow (SOS, relay, rescuer, wearable readings, countdown, location, sightings) with virtual devices and label every value as simulated.
3. WHILE in Real mode, THE System SHALL use only real radios, sensors and contacts.
### R10. Rescuer evidence view
1. THE System SHALL show for each SOS its trigger (manual or automatic), every location clue with source and age, each wearable reading with its measurement time, shaking context, and the number of relays.
2. THE System SHALL end every rescuer view with "The app does not diagnose. Verify in person or call 911."
### R6. Demo and diagnostics
1. THE System SHALL provide a debug screen listing neighbours, outbox contents and recent events.
2. THE System SHALL provide a clearly labelled demo mode for recording the presentation.
3. THE System SHALL provide a simulation screen that runs three virtual nodes on one device using the fake transport, so evaluators without three phones can watch a message hop from A to B to C with its delivery states and times.
4. THE System SHALL label every simulation screen as "Simulation" so it cannot be mistaken for a real delivery.
