---
inclusion: always
---

# Clinical safety and honest uncertainty

These rules apply to code, UI text, notifications, documentation and any AI-generated summary.

- Never infer or state that a person is safe, injured, unconscious, alive or dead from steps, movement, inactivity, or any sensor.
- Only the person's own explicit answer ("I'm OK" / "I need help") counts as a wellbeing confirmation, and it is shown with its timestamp.
- "Need help" is an explicit request and triggers an SOS. Inactivity alone never triggers an SOS.
- Activity after an incident is shown as evidence only. The status stays "unconfirmed".
- Every data point shown to a rescuer or contact states its source, when it was measured, and when it arrived. A late sync of old data is not recent activity.
- Missing data is shown as "no data since <time>". Never present absence of data as immobility.
- Simulated or demo data must be visibly labelled as simulated.
- Wearable steps do not prove the phone is with its owner.
- If an AI summary is ever added (P2), it may list evidence and explain why a case deserves follow-up. It must not assign health, life or death states, and a test must check that.
- Official emergency calling stays available and takes priority. The app says so on first launch.
