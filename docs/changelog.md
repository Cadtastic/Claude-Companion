# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/) once code ships.

## [Unreleased]

### Added

- Look (F2): `:feature-look` card with a live viewfinder; PTT down takes a
  photo, PTT up asks the selected question, and the answer streams over the
  picture. CameraX adapter with configurable lens, rotation correction and
  downscaling for Claude vision; optional motor control for the R1's rotating
  camera; `DescribeImage` use case; `config/camera.json` and
  `config/look.json` (ADR-0009).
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

- `CameraPort` gained `prepare()` and `release()` so features control when
  the camera is open. The placeholder camera was removed.
- The R1 now runs a vanilla, de-Googled LineageOS GSI instead of the Google
  apps build (ADR-0006).
- Duet now runs from its web client in IronFox instead of the official app
  (ADR-0007), because the app needs Google Play services and is reported to
  refuse sign-in on unlocked devices.
- Diagrams in the README and ARD are now Mermaid charts that GitHub renders.
