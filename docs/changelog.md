# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/) once code ships.

## [Unreleased]

### Added

- Desk dock mode (F6): `:feature-dock` screen with a large clock, the next
  calendar events, waiting Duet requests and a short Claude-written brief.
  Opens when a charger connects (from an idle walkie-talkie screen) and closes
  on disconnect; dims after a quiet period and further at night; wheel, PTT
  and touch controls. Calendar from a private iCal link or CalDAV, parsed with
  biweekly, with the account sealed under its own Keystore key and entered on
  the device (**Debug → Calendar**). Configured in `config/dock.json`
  (ADR-0012, [dock.md](dock.md)).
- Conversation history that survives restarts (F1, PRD FR-5): Room 3 database,
  each message sealed with AES-256-GCM under a Keystore key, 7-day and
  100-message retention by default, images not saved unless enabled,
  configurable in `config/history.json`, exported schemas with migration
  tests (ADR-0011).
- Look (F2): `:feature-look` card with a live viewfinder; PTT down takes a
  photo, PTT up asks the selected question, and the answer streams over the
  picture. CameraX adapter with configurable lens, rotation correction and
  downscaling for Claude vision; optional motor control for the R1's rotating
  camera; `DescribeImage` use case; `config/camera.json` and
  `config/look.json` (ADR-0010).
- Walkie-talkie (F1): hold PTT, speak, release; the answer streams on screen
  and is read aloud sentence by sentence. A new press interrupts. Speech is
  recognised on the device with Vosk, using a model downloaded on first run
  and pinned by SHA-256; text-to-speech uses any installed Android engine
  (ADR-0009). Configured in `config/speech.json`.
- Duet approval pager (F5): notification listener that keeps only the
  configured browser's alerts for the Duet origin, wheel and PTT driven cards
  that fire the notification's own intents, a `DuetBridge` that opens the Duet
  URL, and fallbacks for missing access, browser or push
  ([duet-pager.md](duet-pager.md)).
- Launcher skeleton (M2): Gradle multi-module build (`:domain`, `:data`,
  `:data-android`, `:hardware`, `:app`), domain ports with fakes, gesture
  detection for PTT and wheel, layered settings from `config/*.json`,
  Keystore-encrypted API key entry, streaming Claude client on the official
  Java SDK, HOME activity with a debug screen, and CI (ADR-0008).
- README, Unlicense, `.gitignore` that hides dot-directories.
- Project documentation in `docs/`: PRD, ARD, ADRs 0001–0005, feature
  catalogue, roadmap, flashing runbook, configuration spec and contributing
  guide.
- Security and hardening guide (`docs/security.md`) and ADRs 0006–0007.

### Changed

- Scope split into v1 (F1, F2, F5, F6) and v2 (F3, F4, F7–F11). PRD
  priorities now map to releases, and the roadmap has a v2 first wave (M6)
  and second wave (M7).
- `CameraPort` gained `prepare()` and `release()` so features control when
  the camera is open. The placeholder camera was removed.
- The R1 now runs a vanilla, de-Googled LineageOS GSI instead of the Google
  apps build (ADR-0006).
- Duet now runs from its web client in IronFox instead of the official app
  (ADR-0007), because the app needs Google Play services and is reported to
  refuse sign-in on unlocked devices.
- Diagrams in the README and ARD are now Mermaid charts that GitHub renders.
