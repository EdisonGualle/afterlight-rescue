# Requirements: location

## Introduction

Location clues for an SOS when there may be no Internet and no satellite signal. GNSS works offline but not underground or under rubble, so the system combines the current fix, the last known fix, sightings from the nodes that received the SOS, and a short-range signal finder. The rescuer always sees "was near X at time T, according to Y", never "is at X". The user-facing explanation is in the README section "Locating a person without Internet".

## Glossary

- **Fix**: latitude, longitude, accuracy in metres, source and measurement time.
- **Last known fix**: the most recent fix stored on the phone before the SOS.
- **Sighting**: a message signed by the node that received an SOS, carrying that node's position and the reception time.
- **Fixed node**: an always-on device with a configured label and position, for example "Platform 2, Central station".
- **Signal finder**: a rescuer screen that shows whether the Bluetooth signal of the person's phone gets stronger or weaker.

## Requirements

### R1. Fix in the SOS

1. WHEN an SOS is created and a fix measured within the freshness window exists, THE System SHALL include it as the current fix.
2. THE System SHALL include the last known fix with its measurement time when one exists.
3. IF no current fix exists, THEN THE System SHALL mark the SOS "no current fix".
4. THE System SHALL carry every fix inside the encrypted payload only.

### R2. Last known fix

1. WHILE the node is running, THE System SHALL refresh and store the last known fix periodically.
2. THE System SHALL keep only the latest fix and SHALL NOT keep a location history.

### R3. Sightings

1. THE System SHALL follow mesh-network R9 for creating and signing sightings.
2. THE rescuer view SHALL present a sighting as the node's position, not the person's.

### R4. Display

1. THE System SHALL show each clue with its source and its age.
2. WHEN a clue is older than the stale threshold, THE System SHALL mark it as stale.
3. THE System SHALL list clues from most to least recent.

### R5. Signal finder (extension)

1. WHILE an SOS is active, THE System SHALL emit a BLE advertisement with a rotating identifier that only paired rescuers can resolve.
2. THE rescuer view SHALL show the signal-strength trend and SHALL NOT show a distance.

## Candidate correctness properties

- For any set of clues, the display order is by measurement time, newest first.
- For any clue, the shown age equals now minus measurement time, never now minus arrival time.
- No encoded location appears outside the encrypted payload.
