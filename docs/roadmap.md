# Roadmap

Milestones are ordered; each ends with something usable on a real R1.

| Milestone | Scope | Exit criteria |
|-----------|-------|---------------|
| **M0. Foundations** | README, license, PRD, ARD, ADRs, flashing runbook, configuration spec. | Docs merged. |
| **M1. Device bring-up** | Flash the de-Googled GSI, apply the hardening checklist, capture key codes, pick a density, test Duet's web client and its notifications on the small screen. | Key map and Duet findings recorded in docs. |
| **M2. Launcher skeleton** | Gradle modules, HOME activity, DI, ports with fakes, key map loader, settings, secure API key entry, CI. | Launcher boots as HOME; PTT/wheel events visible in a debug screen; tests green. |
| **M3. Core loop (F1)** | Speech in, streaming Claude answer, TTS, history. | Hold-to-talk works end to end on device. |
| **M4. Look and Duet (F2, F5)** | Camera capture with vision, Duet notification pager, Duet handoff. | Both features pass acceptance criteria. |
| **M5. Desk dock (F6)** | Dock dashboard while charging. | v1 feature set (F1, F2, F5, F6) complete and tested on device. |
| **M6. v2 first wave (F3, F4, F9)** | Mode dial with a settings screen, gestures, voice capture to configured targets. | Each feature passes its acceptance criteria on device. |
| **M7. v2 second wave (F7, F8, F10, F11)** | Cellular and offline queue, dev pager, your own tools over MCP, location reminders. | Each feature passes its acceptance criteria on device. |
| **M8. Privacy and security (F12 to F18)** | Security guard master switch, plate-reader camera alerts, tracker detection, report a camera, photo privacy, panic button, hotel check. | Each feature passes its acceptance criteria on device; the guard's battery cost is measured. |

See [changelog.md](changelog.md) for what has shipped.
