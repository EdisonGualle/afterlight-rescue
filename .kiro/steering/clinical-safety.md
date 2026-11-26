---
inclusion: always
---

# Clinical safety and honest uncertainty

These rules apply to code, UI text, notifications, documentation and any AI-generated summary.

- Never infer or state that a person is safe, injured, unconscious, alive or dead from steps, movement, inactivity, or any sensor.
- Only the person's own explicit answer ("I'm OK" / "I need help") counts as a wellbeing confirmation, and it is shown with its timestamp.
- "Need help" is an explicit request and triggers an SOS. Inactivity alone never triggers an SOS, and neither does any single sensor reading.
- An automatic SOS needs two conditions together: an out-of-range wearable reading (for example heart rate below the user's threshold) **and** no answer to an explicit "Are you OK?" question before the countdown ends. It is labelled "automatic: no response" and lists the reading as evidence, never as a diagnosis.
- "No data" (watch disconnected, no recent sample) is a different state from an out-of-range reading. It never starts the countdown.
- Strong phone shaking is shown as context ("strong shaking at 10:39"), never as "earthquake detected".
- The app never calls emergency numbers automatically. It opens the dialer and a human places the call.
- Activity after an incident is shown as evidence only. The status stays "unconfirmed".
- Every data point shown to a rescuer or contact states its source, when it was measured, and when it arrived. A late sync of old data is not recent activity.
- Missing data is shown as "no data since <time>". Never present absence of data as immobility.
- Simulated or demo data must be visibly labelled as simulated.
- Wearable steps do not prove the phone is with its owner.
- If an AI summary is ever added (P2), it may list evidence and explain why a case deserves follow-up. It must not assign health, life or death states, and a test must check that.
- Official emergency calling stays available and takes priority. The app says so on first launch.
