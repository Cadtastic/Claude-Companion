# Architecture Decision Records

Each significant decision gets a short record so the reasoning survives.
Copy [template.md](template.md), give it the next number, and link it here.
Records are never deleted; a changed decision gets a new record that
supersedes the old one.

| # | Decision | Status |
|---|----------|--------|
| [0001](0001-android-gsi-platform.md) | Run an Android GSI instead of rabbitOS | Accepted (Google apps part superseded by 0006) |
| [0002](0002-duet-via-official-app.md) | Use Duet through the official Claude app | Superseded by 0007 |
| [0003](0003-kotlin-clean-architecture.md) | Kotlin, Compose and Clean Architecture modules | Accepted |
| [0004](0004-direct-api-optional-proxy.md) | Call the Claude API directly; proxy is optional | Accepted (tools part superseded by 0016) |
| [0005](0005-public-domain-and-repo-hygiene.md) | Public domain license and repo hygiene rules | Accepted |
| [0006](0006-hardened-degoogled-os.md) | Run a hardened, de-Googled GSI | Accepted |
| [0007](0007-duet-via-web.md) | Use Duet through its web client in a hardened browser | Accepted |
| [0008](0008-launcher-module-layout.md) | Launcher module layout and build tooling | Accepted |
| [0009](0009-offline-speech.md) | Offline speech with Vosk and the platform text-to-speech API | Accepted |
| [0010](0010-camera-and-look.md) | Camera adapter and the Look feature | Accepted |
| [0011](0011-encrypted-conversation-history.md) | Encrypted, short-lived conversation history | Accepted |
| [0012](0012-motion-gestures.md) | Motion gestures from the accelerometer | Accepted |
| [0013](0013-voice-capture-and-sinks.md) | Voice capture, organising with Claude, and capture sinks | Accepted |
| [0014](0014-desk-dock-and-calendar.md) | Desk dock mode and a Google-free calendar | Accepted |
| [0015](0015-dev-pager-and-code-host.md) | Dev pager on the GitHub REST API with a device-held, read-only token | Accepted |
| [0017](0017-location-reminders.md) | Location reminders with on-device geofencing | Accepted |
| [0016](0016-your-own-tools-via-mcp.md) | Your own tools through MCP, run from the device | Accepted |
| [0018](0018-cellular-data-saver-and-offline-queue.md) | Mobile data, a data saver and an offline queue | Accepted |
| [0019](0019-power-policy-and-still-pause.md) | A shared power policy, and pausing location while still | Accepted |
| [0020](0020-security-guard-master-switch.md) | A security guard master switch, off at home | Accepted |
| [0021](0021-report-a-camera-to-openstreetmap.md) | Report a camera as an anonymous OpenStreetMap note, confirmed by the person | Accepted |
| [0022](0022-photo-privacy-guard.md) | Photo privacy guard with on-device detection and sensitive places | Accepted |
| [0023](0023-panic-and-duress-button.md) | A data-only panic and duress button | Accepted |
| [0024](0024-hotel-room-check.md) | A passive hotel room check for cameras and look-alike Wi-Fi | Accepted |
| [0025](0025-guided-setup-script.md) | A guided, resumable setup script in Python | Accepted |
| [0026](0026-unknown-tracker-detection.md) | Unknown tracker detection from passive Bluetooth scans | Accepted |
| [0027](0027-plate-reader-camera-alerts.md) | Plate-reader camera alerts from OpenStreetMap, cached on the device | Accepted |
| [0028](0028-home-button-grid-and-hidden-system-bars.md) | A home button grid that folds away, and hidden system bars | Accepted |
| [0029](0029-duet-in-a-custom-tab.md) | Open Duet in a Custom Tab of the hardened browser, not a WebView | Accepted |
| [0030](0030-optional-api-key.md) | The Claude API key is optional | Accepted |
