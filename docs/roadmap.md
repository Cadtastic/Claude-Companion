# Roadmap

Milestones are ordered; each ends with something usable on a real R1.

| Milestone | Scope | Exit criteria |
|-----------|-------|---------------|
| **M0. Foundations** | README, license, PRD, ARD, ADRs, flashing runbook, configuration spec. | Docs merged. |
| **M1. Device bring-up** | Flash the de-Googled GSI, apply the hardening checklist, capture key codes, pick a density, test Duet's web client and its notifications on the small screen. | Key map and Duet findings recorded in docs. |
| **M2. Launcher skeleton** | Gradle modules, HOME activity, DI, ports with fakes, key map loader, settings, secure API key entry, CI. | Launcher boots as HOME; PTT/wheel events visible in a debug screen; tests green. |
| **M3. Core loop (F1)** | Speech in, streaming Claude answer, TTS, history. | Hold-to-talk works end to end on device. |
| **M4. Look and Duet (F2, F5)** | Camera capture with vision, Duet notification pager, Duet handoff. | Both features pass acceptance criteria. |
| **M5. Dock and modes (F6, F3, F4)** | Dock dashboard, mode dial, gestures. | v1 feature set complete. |
| **M6. Beyond v1 (F7–F11)** | Offline queue, voice capture targets, proxy with tools/MCP, dev pager, location reminders. | Prioritised after v1 use. |

See [changelog.md](changelog.md) for what has shipped.
