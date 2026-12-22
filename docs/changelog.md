# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/) once code ships.

## [Unreleased]

### Added

- The Claude API key is optional (ADR-0030). First-run setup offers
  **Continue without a key**, and **⚙ Settings › Claude API key** adds,
  replaces or removes one later. Without a key, hold-to-talk, modes, Look,
  tools and camera reports are hidden; notes, the dev pager, the dock and the
  room check keep the parts that don't need Claude. Double PTT opens the Duet
  pager either way.
- Duet opens in a panel: the Duet page now shows claude.ai/duet as an
  IronFox Custom Tab over Companion instead of switching to the full
  browser. IronFox keeps the sign-in, push alerts and site isolation, and
  Back returns to Companion. `duetOpenAs` in `config/integrations.json`
  switches back to the full browser (ADR-0029).
- Home screen: the shortcuts are now a grid of buttons that stays usable at
  every text size. While an answer or a notice is up, they fold into a **☰**
  menu; **Clear screen** or Back brings them back. Android's navigation bar
  is hidden inside the launcher (swipe up to show it). Buttons, columns and
  bars are set in `config/display.json` (ADR-0028,
  [configuration.md](configuration.md#display)).
- App icon: an original adaptive launcher icon ("Wheel spark", a coral spark
  in an open ring like the R1 scroll wheel) with a themed-icon layer, all
  vector. Colours and artwork are easy to swap for a fork
  ([development.md](development.md#app-icon)).
- Text size: the launcher's text is 30% larger by default and adjustable
  under **⚙ Settings › Text size** (A− / A+, 100% to 200%), independently of
  Android's font size. `config/display.json` sets the default and the steps
  ([configuration.md](configuration.md#display)).
- Unknown trackers (F14, ADR-0026): a guarded feature that listens
  passively for AirTag and Find My, Find Hub, SmartTag, Tile and DULT tags
  and alerts when one has been with you at 3 places over 30 minutes.
  Location is used only while a tag is around; the saver tier scans in
  short windows. **⚙ Settings › Unknown trackers** lists suspects with play
  sound (DULT tags) and ignore (sealed on the device). `config/trackers.json`
  ([trackers.md](trackers.md)).
- Security guard (F12, ADR-0020): one switch (off, on, auto) for the
  battery-heavy privacy and security features, under **⚙ Settings ›
  Security guard**. Auto pauses them at home, recognised by home Wi-Fi, a
  home Bluetooth device or a marked place, all sealed on the device. The
  critical battery tier pauses the guard. Features join through
  `GuardedFeature`; `config/guard.json` tunes timings and per-feature
  switches ([guard.md](guard.md)).
- Plate-reader alerts (F13, ADR-0027): the first guarded feature. A spoken
  warning and a notification when you approach a licence plate reader
  mapped in OpenStreetMap that is near, ahead and facing you. Cameras are
  downloaded from an Overpass server for 25 km around a 5 km grid point
  (never your position), kept sealed on the device for offline use and
  refreshed weekly on Wi-Fi. Fix rate follows the nearest camera and the
  power tier. `config/alpr.json` ([alpr.md](alpr.md)).
- Report a camera (F15, ADR-0021): `:feature-camerareport` screen
  (**⚙ Settings › Report a camera**). Photograph a surveillance camera or
  ALPR; Claude classifies the photo into closed sets; the draft OpenStreetMap
  note is shown exactly as it would be posted, with suggested tags, open
  camera notes nearby and a disclosure line. Unsure answers need the
  person's own words; a rough fix blocks posting; posting needs a wheel press
  and a PTT confirmation. Anonymous notes, no photo upload, Claude never gets
  the location. `config/camerareport.json`
  ([camera-report.md](camera-report.md)).
- Hotel room check (F18, ADR-0024): **⚙ Settings › Room check** scans
  nearby Wi-Fi and listens for mDNS and SSDP on the joined network, flags
  camera makers' access points, camera set-up hotspots, devices offering
  video and look-alike networks, and has Claude explain the findings
  without sending addresses. Lists of makers and patterns live in
  `config/roomcheck.json`.

- Panic and duress button (F17, ADR-0023, [panic.md](panic.md)): five quick
  PTT presses on any screen start a five-second countdown (wheel, Cancel or
  Back stops it), then an alert with your message, location, a map link and
  battery goes to your own ntfy topics or JSON webhooks, followed by
  location updates until you mark yourself safe. Data only: it never calls
  or texts anyone, and every screen and message says so. Optional safe PIN,
  a duress PIN that looks like "safe" but tells contacts and keeps updating
  in secret, optional wipe of the launcher's data on duress, discreet mode,
  and a test message. Contacts and PIN hashes sealed with their own Keystore
  key; `config/panic.json`; `:feature-panic`.

- Setup script (`scripts/r1-setup`, ADR-0025,
  [setup-script.md](setup-script.md)): one resumable tool for the stock
  backup, bootloader unlock, GSI flash, first-boot settings, security and
  battery hardening and app installs. Dry-run mode, typed confirmation
  before anything is erased, verified downloads, and pauses for the steps
  only a person can do. PowerShell and bash launchers over one Python
  package; CI tests it on Windows, macOS and Linux. It refuses to act when
  two devices are attached (counted by line, so a shared placeholder serial
  cannot hide one), re-asks if the device describes itself differently
  after a mode switch, and does not trust a v3.1-only APK signature.

- Photo privacy guard (F16, ADR-0022, [privacy.md](privacy.md)): faces and
  number plates are covered on the device before a Look photo is sent,
  queued or saved, using the OpenCV zoo's YuNet and LPD-YuNet models on ONNX
  Runtime (downloaded on first use, pinned by SHA-256). A photo that cannot
  be checked is dropped. Saved places can be marked sensitive under
  **Settings › Privacy guard**; inside them the camera (and optionally the
  microphone) stays off. `config/privacy.json`.
- Power policy (ADR-0019): one battery tier (normal, saver, critical) for
  every feature, from the battery level, the system battery saver and
  `config/power.json`. Gestures pause below 30%; location fixes get rarer
  in saver and stop in critical until the battery recovers.
- Location reminders pause GPS fixes while the R1 stays put and resume on
  the significant-motion sensor (`pauseWhenStill`, `stillAfterMs`,
  `stillRadiusMeters` in `config/reminders.json`).
- Battery guide ([battery.md](battery.md)): post-flash settings ranked by
  impact, how to measure standby drain with `batterystats`, and how to
  check deep sleep and location providers on the GSI.
- Dev pager (F8): `:feature-devpager` screen (**Dev** on the walkie-talkie
  screen). Open pull requests of configured GitHub repositories as cards with
  their check runs and commit statuses, failing first, with a **Claude
  session** badge for `claude/` branches. Hold PTT (or tap) to ask Claude
  about the card; it reads the failing check's annotations and the end of its
  job log and answers in a stateless request outside history. Fine-grained,
  read-only token sealed with its own Keystore key and entered on the device;
  ETag revalidation keeps polling off the rate limit. `config/devpager.json`
  (ADR-0015, [dev-pager.md](dev-pager.md)).
- Away from Wi-Fi (F7): connection state in the walkie-talkie header
  (mobile data, roaming, saving data, offline, items waiting); a data saver
  on metered networks that shrinks Look photos, can swap the default mode and
  holds the speech model download for Wi-Fi; and an encrypted offline queue
  for walkie-talkie questions, Look photos and voice captures, sent oldest
  first with backoff once back online. SIM and APN setup in
  [cellular.md](cellular.md); `config/network.json` (ADR-0018).
- Location reminders (F11): `:feature-reminders` screen (**⚙ Settings ›
  Places and reminders**). Say "remember this place as the gym", "when I get
  to the gym, remind me to stretch" or "when I leave here, remind me to take
  my keys". Claude reads the request from the words and place names only;
  places are saved from a local fix, sealed with their own Keystore key, and
  watched by a foreground service over the platform `LocationManager` with a
  battery-aware polling policy, hysteresis and no Google services.
  `config/reminders.json` (ADR-0017, [reminders.md](reminders.md)).

- Your own tools (F10): Claude can use your MCP servers. Add a server under
  **⚙ Settings › Set up tools**, load its tools and set each to Ask, Auto or
  Off. Servers on the device route are reached directly by the R1 (MCP
  Streamable HTTP 2026-07-28, with a fallback to the 2025-11-25 handshake);
  Ask tools show a confirm card and are read aloud, PTT allows and the wheel
  skips. Public servers can use the Claude API's MCP connector, limited to
  Auto tools. Servers and tokens are sealed under their own Keystore key;
  policy in `config/tools.json`, off by default. Resolves ADR-0004's open
  tools question without a proxy (ADR-0016, [tools.md](tools.md)).

- Voice capture (F9): `:feature-capture` screen (**Note** on the
  walkie-talkie screen). Hold PTT and ramble; Claude turns it into tasks and
  notes that go to the configured sinks: an encrypted list on the device, an
  HTTPS webhook with an optional bearer token, and email-to-self through the
  mail app. Destinations are entered on the device and sealed with a Keystore
  key; the transcript is kept as a note if Claude can't organise it, and on
  the device if no sink takes it. `config/capture.json` (ADR-0013).
- Desk dock mode (F6): `:feature-dock` screen with a large clock, the next
  calendar events, waiting Duet requests and a short Claude-written brief.
  Opens when a charger connects (from an idle walkie-talkie screen) and closes
  on disconnect; dims after a quiet period and further at night; wheel, PTT
  and touch controls. Calendar from a private iCal link or CalDAV, parsed with
  biweekly, with the account sealed under its own Keystore key and entered on
  the device (**⚙ Settings › Debug screen › Calendar**). Configured in `config/dock.json`
  (ADR-0014, [dock.md](dock.md)).
- Flashing runbook: download table for every computer tool and on-device app
  with official links, versions and install checks (Windows first, macOS and
  Linux noted); journey, boot-mode and troubleshooting diagrams; link to an
  interactive walkthrough.
- Motion gestures (F4): lying the R1 face-down mutes spoken answers and, with
  Do Not Disturb access, silences notifications (priority only, alarms still
  ring); picking it up after a rest returns to the home card. Accelerometer
  sampled only while the launcher is on screen, at 5 Hz, paused in battery
  saver; each gesture can be turned off in `config/gestures.json`. Debug
  screen shows the live posture (ADR-0012).
- Mode dial (F3): the scroll wheel steps through the modes in
  `config/modes.json` on the walkie-talkie screen, the next PTT press uses the
  mode shown, and the pick survives restarts. The mode is shown in the header
  and flashes large on each change; Look uses it unless `look.modeId` pins a
  mode. New default modes **Coder** and **Coach**. `ModeDial` use case and
  `ModeSelectionStore` port.
- Settings screen (**⚙**): pick a mode by touch, clear conversation history
  with a confirmation (`ClearHistory` use case), and reach the debug screen.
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

- Flashing has one repo doc again: the separate walkthrough page and its
  SVGs were folded into `docs/flashing.md`. mtkclient commands fixed to
  `python mtk.py`; `vbmeta` now comes from the stock backup.
- The `MotionSensor` port is replaced by `Accelerometer`, which delivers raw
  samples; posture detection moved to `:domain` (ADR-0012).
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
