---
inclusion: fileMatch
fileMatchPattern: ["feature/**", "core/designsystem/**", "**/res/values*/strings.xml"]
---

# Accessibility and UX rules

- Dark, high-contrast theme. Meet at least WCAG AA contrast.
- Touch targets are at least 48 dp. The SOS button is large and reachable with one hand.
- State is never conveyed by colour alone. Use text plus an icon plus colour.
- Every actionable element has a content description for TalkBack. Dynamic state changes are announced.
- The SOS action has a short, cancellable countdown with haptic feedback and an accessible announcement. Accidental triggers must be easy to cancel.
- Uncertainty is always visible: show "unconfirmed", the data source, and its age ("last data 12 min ago").
- Use plain, calm language in short sentences. Emergency screens contain no decoration that competes with the primary action.
- All user-visible strings come from string resources (English). No hard-coded text in composables.
- Support font scaling up to 200% without clipping the primary action.
