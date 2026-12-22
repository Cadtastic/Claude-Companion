# Product Requirements Document (PRD)

| | |
|---|---|
| **Product** | Claude Companion for the Rabbit R1 |
| **Status** | Draft v0.1 |
| **Last updated** | 2026-12-18 |
| **Related** | [ARD](ard.md) · [ADRs](adr/README.md) · [Roadmap](roadmap.md) |

## 1. Summary

Claude Companion turns a Rabbit R1 into a dedicated, hardware-first Claude
device. The R1 runs a hardened, de-Googled Android image, Claude Duet runs in
a hardened browser, and a custom launcher maps Claude features onto the R1's
push-to-talk (PTT) button, scroll wheel, rotating camera and sensors.

## 2. Problem

- The R1 ships with useful hardware but little lasting utility on its stock
  software. Many units sit unused.
- Phones are general-purpose and slow to reach for: unlock, find the app, tap,
  type. There is no single physical "talk to Claude" or "approve that" control.
- Claude Duet can ask for approval before important actions, but those
  requests compete with every other phone notification.

## 3. Goals

| ID | Goal |
|----|------|
| G1 | One-handed, eyes-optional access to Claude through PTT and the wheel. |
| G2 | Run Claude Duet on the R1, unmodified, on a hardened OS with no Google apps or services. |
| G3 | Make the R1 the fastest way to see and answer Duet approvals. |
| G4 | Anyone with an R1 can fork, configure and install it without code changes. |
| G5 | No personal data or secrets ever enter the repository. |

## 4. Non-goals

- Re-implementing or reverse-engineering Duet or the Claude app.
- Bypassing Play Integrity or other app-attestation checks.
- Supporting devices other than the R1 in v1 (the code should not prevent it).
- Running a language model on the device.
- Shipping a hosted backend that users must trust. Any proxy is self-hosted
  and optional.
- Distributing modified Rabbit firmware.

## 5. Users

| Persona | Description | Needs |
|---------|-------------|-------|
| **Owner** | Has an R1 and a Claude account, comfortable following a flashing guide. | Quick voice and camera access to Claude; Duet approvals at hand. |
| **Forker** | Developer who forks the repo to adapt it to their own R1 and tools. | Clear docs, configuration instead of code edits, clean seams to extend. |
| **Contributor** | Sends fixes or features upstream. | Architecture docs, conventions, decision records. |

## 6. Features and scope

Priority: **P0** = v1, **P1** = v2 first wave, **P2** = v2 second wave,
**P3** = v3 privacy and safety features (chosen by the owner on 2026-12-18).
The owner set this split on 2026-12-17: v1 is F1, F2, F5 and F6, and
everything else moves to v2.

| ID | Feature | Priority | Summary |
|----|---------|----------|---------|
| F1 | Walkie-talkie Claude | P0 | Hold PTT, speak, get a streamed on-screen answer and a spoken reply. |
| F2 | Look | P0 | Capture a photo and ask Claude about it; document mode files captures as notes. |
| F5 | Duet approval pager | P0* | Show Duet notifications as cards; wheel to review, PTT to open or reply. |
| F6 | Desk dock mode | P0 | While charging, show a glanceable dashboard. |
| F3 | Mode dial | P1 | Wheel selects persona/model (e.g. Quick, Deep, Coder, Coach). |
| F4 | Gestures | P1 | Face-down mutes; pick-up shows the briefing card. |
| F7 | Away from Wi-Fi | P2 | Works on cellular data; degrades gracefully offline. |
| F9 | Voice capture | P1 | Long dictation turned into tasks or notes and sent to a configured target. |
| F8 | Dev pager | P2 | PR, CI and coding-session status; ask about a failing check. |
| F10 | Your own tools | P2 | Claude uses the user's own MCP servers, asking before actions (ADR-0016). |
| F11 | Location reminders | P2 | GPS-triggered reminders. |
| F12 | Security guard | P3 | One switch for battery-heavy privacy and security features, off at home. |
| F13 | Plate-reader alerts | P3 | Spoken warning when approaching a mapped ALPR that faces you; OSM data cached offline (ADR-0027). |
| F15 | Report a camera | P3 | Photograph a surveillance camera; Claude helps identify it; post a confirmed OpenStreetMap note (ADR-0021). |
| F16 | Photo privacy guard | P2 | Hide faces and plates on the device before photos leave; camera off in sensitive places (ADR-0022). |
| F17 | Panic and duress button | P2 | Five PTT presses alert your own contacts over data with your location; never calls 911 (ADR-0023). |
| F18 | Hotel room check | P3 | Passive scan for likely cameras and look-alike Wi-Fi, explained by Claude. |

\* F5 depends on what Duet puts into its Android notifications. If they lack
the needed content, F5 falls back to "notify and open Duet" (see Risks).

Feature details and acceptance criteria are in [features.md](features.md).

## 7. Functional requirements

| ID | Requirement | Feature |
|----|-------------|---------|
| FR-1 | The launcher registers as the Android HOME app and starts on boot. | All |
| FR-2 | PTT press/release and wheel up/down/press are delivered as domain events, using a user-configurable key map. | All |
| FR-3 | Holding PTT records speech; releasing it sends the transcript to Claude. | F1 |
| FR-4 | Responses stream to screen as they arrive and are spoken via TTS; any PTT press interrupts speech. | F1 |
| FR-5 | Conversation history persists locally and can be cleared from settings. | F1 |
| FR-6 | The Look card captures a still image and sends it with the spoken question. | F2 |
| FR-7 | A double-press of PTT (configurable) opens Duet in the configured browser. | F5 |
| FR-8 | With user-granted notification access, Duet notifications are shown as cards. | F5 |
| FR-9 | Dock mode activates on charge (configurable) and shows time, next event and pending Duet items. | F6 |
| FR-10 | Model IDs, personas and system prompts are configurable, not hard-coded. | F1, F3 |
| FR-11 | The API key is optional (ADR-0030): it is entered on the device and stored with the Android Keystore. | All |
| FR-12 | First-run setup walks the user through the optional API key, key map test and permissions. | All |

## 8. Non-functional requirements

| ID | Category | Requirement |
|----|----------|-------------|
| NFR-1 | Latency | First streamed token visible within 2 s of PTT release on a good connection (excluding model latency outliers). |
| NFR-2 | Usability | Every P0 flow works one-handed using only PTT and the wheel; touch is optional. |
| NFR-3 | Readability | Layouts are legible on a 2.88" screen at the documented density. |
| NFR-4 | Privacy | No telemetry. Audio and images are sent only to the configured Claude endpoint, only on explicit user action. |
| NFR-5 | Security | Secrets never in source, logs or backups; Keystore-backed storage. The device follows the hardening baseline in [security.md](security.md); the launcher uses no Google services. |
| NFR-6 | Portability | No R1-specific code outside the hardware adapter module. |
| NFR-7 | Maintainability | Clean Architecture: domain module has no Android dependencies and is unit-tested. |
| NFR-8 | Battery | Idle launcher holds no wake locks; sensors used only while a feature needs them. |
| NFR-9 | Openness | Public domain (Unlicense); every user-specific value is configuration. |

## 9. Success metrics

Personal-device project, so metrics are qualitative checks:

- The R1 replaces the phone for quick Claude questions for a week of normal use.
- A Duet approval can be answered from the R1 in under 5 seconds from the alert.
- A forker goes from a stock R1 to a working launcher using only `docs/`.

## 10. Assumptions and dependencies

- The R1 bootloader can be unlocked through Rabbit's developer mode and an
  Android 14 GSI runs on it (community-reported).
- Duet's web client works in IronFox on the R1 and Duet is available on the
  user's plan and country.
- Anthropic's Java SDK is usable from Kotlin on Android.
- A speech-to-text engine that does not need Google is good enough for F1.

## 11. Risks

| Risk | Impact | Mitigation |
|------|--------|------------|
| Duet web client sends no push without Google, or blocks the browser | F5 reduced to open Duet | Test in M1; fall back to "open Duet"; revisit if Anthropic changes its client. |
| Duet UI unusable on 2.88" screen | F5/G2 weakened | Density tuning; fall back to a Claude API "Duet-lite" mode. |
| Duet notifications lack actionable content | F5 reduced to alert + open | Ship the fallback; revisit if Duet gains an API. |
| PTT not exposed as a key event on the GSI | F1 blocked | Key map discovery tool; accessibility-service or root fallback. |
| GSI regressions (camera, widgets) | Features degrade | Document known-good builds; keep the hardware layer swappable. |
| API cost surprises | User cost | Configurable model per mode; token usage shown in settings. |

## 12. Open questions

1. Direct API key on device vs. a thin self-hosted proxy from day one? (See ADR-0004.)
2. ~~Which targets should voice capture (F9) support first?~~ Decided in
   [ADR-0013](adr/0013-voice-capture-and-sinks.md): the local list, a webhook and email-to-self.
3. Is camera-motor control (needs root) worth supporting?
