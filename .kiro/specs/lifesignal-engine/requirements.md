# Requirements: lifesignal-engine

## Introduction
Deterministic wellbeing rules based on explicit user answers and activity evidence, including Health Connect steps. The engine never diagnoses and never declares a person safe, injured, alive or dead.

## Glossary
- **Check-in**: a "Are you OK?" request with a response window.
- **Activity sample**: steps with source, measurement start and end, and ingestion time.
- **Incident time**: the time of the SOS or check-in request used as the reference.

## Requirements

### R1. Check-in responses
**User story:** As a person who receives a check-in, I want to answer in one tap, so that my contacts know my situation.

1. WHEN the user chooses "I'm OK", THE System SHALL record `CONFIRMED_BY_USER` with the time.
2. WHEN the user chooses "I need help", THE System SHALL create an SOS immediately.
3. WHEN the user chooses "Later", THE System SHALL reschedule the check-in and record `POSTPONED`.
4. IF the response window passes without an answer, THEN THE System SHALL record `UNCONFIRMED` and offer a proportionate reminder to an authorised contact.

### R2. Activity evidence
1. WHEN an activity sample has `measuredStart` at or after the incident time, THE System SHALL show "activity detected" with its source and measurement time.
2. WHEN activity is detected and the user has not answered, THE System SHALL keep the status `UNCONFIRMED` and display "activity detected; wellbeing still unconfirmed".
3. THE System SHALL use the measurement time, not the ingestion time, to decide whether activity is recent.
4. WHEN a sample was ingested long after it was measured, THE System SHALL label it "late sync".

### R3. Missing data and inactivity
1. WHEN no samples exist since a given time, THE System SHALL show "no data since <time>" and SHALL NOT infer immobility.
2. WHEN no steps are measured for 60 minutes, THE System SHALL display that fact as information only and SHALL NOT create an SOS.

### R4. Health Connect
1. WHEN the user grants permission, THE System SHALL read steps with data origin, start and end time, and last-modified time.
2. IF Health Connect is unavailable or permission is denied, THEN THE System SHALL work without activity data.
3. WHERE demo mode is enabled, THE System SHALL accept simulated samples and SHALL label them as simulated everywhere they appear.

### R6. Heart-rate escalation
**User story:** As a person wearing a watch, I want the app to ask me if I am OK when a reading is out of range, and to call for help only if I do not answer.
1. WHEN a heart-rate sample measured in the last few minutes is below the user's low threshold or above the high threshold, THE System SHALL ask "Are you OK?" on the phone and watch with vibration and sound.
2. WHEN the user answers "I'm OK", THE System SHALL record `CONFIRMED_BY_USER` and stop the escalation.
3. WHEN the user answers "I need help", THE System SHALL create a manual SOS immediately.
4. IF no answer arrives before the countdown ends, THEN THE System SHALL create an SOS with trigger `AUTOMATIC_NO_RESPONSE` that lists the reading, its source and its measurement time.
5. IF the latest sample is older than the freshness window, THEN THE System SHALL show "no data since <time>" and SHALL NOT start the countdown.
6. THE System SHALL use a default countdown of 120 seconds that the user can change within safe bounds.
### R7. Shaking context
1. WHEN the phone measures acceleration above the shaking threshold for a sustained period, THE System SHALL record a "strong shaking" event with its time.
2. THE System SHALL show shaking only as context and SHALL NOT label it an earthquake.
### R5. Safety invariants
1. THE System SHALL NOT output a state that says a person is safe, injured, alive or dead based on sensor data.
2. THE System SHALL expose the evaluation as a pure function `evaluate(checkin, samples, now)` that returns a state, its evidence and the age of each datum.
3. IF an AI summary is added, THEN THE System SHALL list evidence only and SHALL pass a test that rejects any health, life or death claim.

## Candidate correctness properties
- For any inputs, the result is never "confirmed" unless the user answered "I'm OK".
- For any samples, ingestion time never changes whether activity counts as post-incident.
- For any inactivity duration, no SOS is created without an explicit user request.
