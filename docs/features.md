# Features

Feature catalogue with behaviour, acceptance criteria and open questions.
IDs match the [PRD](prd.md). Priorities: P0 = v1, P1 = v2 first wave,
P2 = v2 second wave, P3 = v3 privacy and safety (see [roadmap](roadmap.md)).

The Claude API key is optional. Without one, features that only work by asking
Claude are hidden and the rest keep the parts that don't need it; the table in
[ADR-0030](adr/0030-optional-api-key.md) lists each. Double PTT opens the Duet
pager either way.

## F1. Walkie-talkie Claude (P0)

Hold PTT, speak, release. The answer streams on screen and is spoken aloud.

- **Acceptance:** transcript shown while speaking; first token on screen within
  2 s on Wi-Fi; a new PTT press stops speech; conversation persists across
  reboots; history can be cleared (**⚙ Settings › Clear history**, with a
  confirmation).
- **Speech:** recognised on the device with Vosk and spoken through Android's
  text-to-speech API with an F-Droid engine (ADR-0009). Configured in
  `config/speech.json`.
- **Status:** speech in, streaming answer and spoken reply are implemented;
  persistent history arrives with Room. Accuracy of the small Vosk model on
  the R1's microphones still needs a device test.

## F2. Look (P0)

On the Look card, hold PTT and ask about what the camera sees ("what is this?",
"read this label"). Document mode captures whiteboards or receipts and turns
them into notes.

- **Acceptance:** capture happens on PTT down; image and question sent
  together; result readable on the small screen.
- **Status:** implemented (ADR-0010). Open the Look card with **Look** on the
  walkie-talkie screen (or from the debug screen). The wheel picks a question while aiming (defaults: "What is this?"
  and "Read it"), PTT down takes the photo, PTT up sends it, and the answer
  streams over the viewfinder. Once answered, the wheel scrolls the answer and
  a wheel press goes back to aiming. A PTT press during an answer starts a new
  one. Questions, model and camera are configured in `config/look.json` and
  `config/camera.json` ([configuration](configuration.md#camera)).
- **Rotating camera:** the R1's camera sits on a motor. Look tries to raise
  it on open and stow it on close through the motor's sysfs node, which only
  works if the launcher may write that node (normally needs root, which the
  hardening baseline leaves off). Otherwise the camera stays where it is and
  you aim the R1. If the picture comes out sideways or upside down, set
  `extraRotationDegrees`.
- **Open:** spoken questions arrive with speech-to-text (F1); document mode and
  where its notes go (see F9 targets); whether the GSI leaves the camera
  facing out or down (first device test).

## F3. Mode dial (P1)

Scroll the wheel to pick a mode before pressing PTT. A mode is a name, model ID,
system prompt and voice. Defaults: **Quick** (fast model), **Deep** (most
capable model), **Coder**, **Coach**. Modes are defined in configuration.

- **Acceptance:** mode visible on every screen; switching takes one wheel move;
  user can add, edit and remove modes.
- **Status:** implemented. On the walkie-talkie screen the wheel steps through
  the modes (down = next, up = previous, wrapping at the ends); the mode's
  name and position (for example "Deep · 2/4") sit in the header, and its
  name flashes large for a moment after each step. The next PTT press uses
  the mode shown, and the choice survives restarts. Tap the mode name, or use
  **⚙ Settings**, to pick by touch. Look shows and uses the dial's mode
  unless `look.modeId` pins one. Modes are added, edited and removed in
  `config/modes.json` ([configuration](configuration.md#modes-and-models));
  there is no on-device mode editor yet. The Duet pager and the debug screen
  send nothing to a mode, so they show none. Clearing history while an
  answer is still streaming keeps that last exchange; clear again after it
  ends.

## F4. Gestures (P1)

Face-down mutes speech and notifications. Picking the device up shows the
briefing card.

- **Acceptance:** gestures can each be turned off; no sensor polling when off.
- **Status:** implemented (ADR-0012), thresholds untested on the R1. Lay the
  R1 face-down and spoken answers stop (the text still shows); with Do Not
  Disturb access allowed, notifications go quiet too, in priority-only mode
  so alarms still ring. Turn it over and everything comes back. Picking it up
  after it has rested for 5 s returns to the home card, which is the
  walkie-talkie screen until the briefing card (F6) lands; Look and the debug
  screen stay put. The sensor runs only while the launcher is on screen,
  samples at 5 Hz and pauses in battery saver. Configured in
  `config/gestures.json` ([configuration](configuration.md#gestures)); the
  debug screen shows the live posture and the Do Not Disturb grant.
- **Open:** waking the screen on pick-up (needs a wake-up sensor and a wake
  lock); which card pick-up shows once F6 adds the briefing.

## F5. Duet approval pager (P0, depends on Duet notifications)

Duet asks before important actions. The launcher shows those notifications as
cards. Scroll to review, press PTT to open or answer, double-press PTT to open
Duet in the browser (ADR-0007).

- **Acceptance:** with notification access granted, a new Duet notification
  appears as a card within 1 s; PTT triggers the notification's own action.
- **Fallback:** if notifications carry no actionable content, the card shows an
  alert and PTT opens Duet.
- **Open:** whether Duet's web client sends push through IronFox and
  UnifiedPush, and what the notifications contain (needs a hardware test).
- **Status:** implemented in `:feature-duet` with fallbacks for every open
  question; unverified on hardware. Setup and controls:
  [duet-pager.md](duet-pager.md).

## F6. Desk dock mode (P0)

While charging, show a glanceable dashboard: time, next calendar event, pending
Duet items, a short brief.

- **Acceptance:** activates on charger connect (configurable); readable from
  arm's length; screen dimming schedule configurable.
- **Calendar:** Google-free: a private iCal link or a CalDAV calendar, entered
  on the device and stored encrypted (ADR-0014).
- **Status:** implemented in `:feature-dock` with `DockDashboard` and
  `GenerateBrief` in `:domain`, calendar readers in `:data` and a charger
  monitor in `:hardware`. Plugging in opens the dock from an idle
  walkie-talkie screen; the wheel moves through Duet requests, PTT rewrites the
  brief, double PTT opens the pager and a wheel press leaves. Setup, controls
  and privacy: [dock.md](dock.md). Unverified on hardware: brightness control,
  charging detection and readability.

## F7. Away from Wi-Fi (P2)

Works on cellular data with a SIM. Shows connection state clearly and queues
voice captures when offline.

- **Acceptance:** works on mobile data with no settings changed; connection
  state visible on the home screen; nothing said offline is lost; uploads are
  smaller on metered networks.
- **Status:** implemented (ADR-0018), untested on the R1's modem. The
  walkie-talkie header shows **Mobile data**, **Roaming**, **Saving data** or
  **Offline** and how many items wait. On metered networks Look photos shrink
  to 1024 px and the speech model download waits for Wi-Fi. Offline,
  walkie-talkie questions and Look photos are queued (encrypted) and asked
  once back online, oldest first; answers show on the talk screen. Voice
  captures are kept as a note and organised and sent to the webhook later.
  SIM and APN setup, behaviour and troubleshooting:
  [cellular.md](cellular.md); settings in `config/network.json`
  ([configuration](configuration.md#network)).
- **Open:** whether the GSI brings up mobile data on the R1 without extra
  radio setup; a background job so the queue drains even if the launcher
  process is stopped.

## F8. Dev pager (P2)

PR, CI and coding-session status on the wheel; hold PTT to ask about a failing
check. Needs a token for the code host, stored like the API key.

- **Acceptance:** open pull requests of the configured repositories show as
  cards with their check status; failing checks are easy to spot; holding PTT
  asks Claude about the card on screen with the failing check's details; the
  token is read-only, entered on the device and never in the repo.
- **Status:** implemented (ADR-0015) in `:feature-devpager`. Tap **Dev** on
  the walkie-talkie screen. GitHub REST API with a fine-grained, read-only
  token sealed on the device; cards sorted failing first; the wheel moves
  between cards; hold PTT, speak and release (or just tap) to ask; Claude gets
  the checks, annotations and the end of the failing job's log, quoted as
  untrusted data, in a stateless request outside history. Coding sessions
  have no public API, so pull requests on `claude/` branches are marked
  **Claude session**. Setup and controls: [dev-pager.md](dev-pager.md).
- **Open:** readability and speech accuracy on the device; other code hosts
  (GitLab, Forgejo) as further adapters; a GitHub App or push updates through
  the proxy (F10).

## F9. Voice capture (P1)

Ramble while holding PTT; Claude turns it into tasks or notes and sends them to
a configured target.

- **Acceptance:** nothing said is lost once PTT is released; items show on
  the small screen with where each was sent; destinations are set on the
  device, never in the repo.
- **Status:** implemented (ADR-0013). Tap **Note** on the walkie-talkie
  screen, hold PTT and ramble, release. Claude splits it into tasks and notes
  (due dates stay in your words) and sends them to the sinks in
  `config/capture.json`: the encrypted list on the device (default), a
  webhook (HTTPS JSON, optional bearer token) and email-to-self through the
  mail app. Set the webhook and address on the **Setup** page. The words are
  saved on the device before Claude sees them; if Claude can't organise
  them, the transcript is kept as one note; unless the device list or a
  webhook took the capture, it stays on the device. The wheel scrolls; a wheel press clears the result.
- **Open:** retrying undelivered captures (F7 offline queue); an MCP target
  using F10's tool servers; Vosk accuracy on long rambles (device test).

## F10. Your own tools (P2)

Claude can use the person's own MCP servers, for example home automation or
work APIs, without a proxy. The R1 talks to servers on the home network itself
and asks before actions; public servers can instead be called by the Claude
API's MCP connector, limited to tools that may run without asking. See
[tools.md](tools.md) and [ADR-0016](adr/0016-your-own-tools-via-mcp.md).

- **Acceptance:** servers, tokens and per-tool permissions are entered on the
  device and stored encrypted; nothing personal is in the repo; a tool set to
  Ask never runs without a PTT press (the wheel or a timeout declines);
  tools are off until turned on; history keeps only the question and answer.
- **Status:** implemented (ADR-0016). Unverified on hardware: Home Assistant
  with a long-lived token, the confirm card on the small screen.
- **Open:** OAuth sign-in for servers that require it; an MCP target for voice
  capture (F9).

## F11. Location reminders (P2)

"When I get to <place>, remind me to …" using geofences. Places are stored only
on the device.

- **Acceptance:** reminders set by voice fire on arrival or departure without
  Google services; places never leave the device or enter the repo; battery
  use stays low while every place is far away.
- **Status:** implemented (ADR-0017, [reminders.md](reminders.md)). Open
  **⚙ Settings › Places and reminders**, hold PTT and say "remember this place
  as the gym", then "when I get to the gym, remind me to stretch" (or "when I
  leave here…"). Claude reads the request from the words and the saved place
  names only. A foreground watcher polls the platform location providers,
  more often and precisely near a place and less on low battery, and
  announces a reminder with a notification and speech. Places are sealed with
  their own Keystore key. Tuning in `config/reminders.json`.
- **Open:** device test of providers, time to first fix and battery drain;
  a shortcut from the walkie-talkie screen; editing a place's radius on the
  device.

## F12. Security guard (P3)

One master switch (off, on, auto) for the battery-heavy privacy and security
features, pausing them at home.

- **Acceptance:** one switch turns every guarded feature on or off; auto mode
  pauses them at home and resumes them on leaving without user action; home
  can be set by place, Wi-Fi or Bluetooth and never leaves the device; a
  nearly empty battery pauses the guard.
- **Status:** implemented (ADR-0020, [guard.md](guard.md)). **⚙ Settings ›
  Security guard**. Home Wi-Fi and Bluetooth are checked for free; a home
  place adds a low-power fix every 5 minutes only when needed. Features
  join by binding a `GuardedFeature`. Tuning in `config/guard.json`.
- **Open:** device test of the Wi-Fi name, Bluetooth broadcasts and battery
  cost; NFC is impossible on the R1 (no NFC chip). F13 (plate-reader
  alerts) and F14 (unknown trackers) are the guarded features so far.

## F13. Plate-reader alerts (P3)

A short spoken warning when you approach a licence plate reader (ALPR) that
faces you, from OpenStreetMap data kept on the device.

- **Acceptance:** warns once per pass about a mapped reader that is near,
  ahead and facing you (or whose direction is unmapped); works offline from
  a cached area; the map server never gets your position, only a coarse
  grid cell; stale data waits for Wi-Fi under the data saver; runs only
  while the security guard is active; OSM attribution shown.
- **Status:** implemented (ADR-0027, [alpr.md](alpr.md)). A guarded feature
  (id `alpr`): turn on the security guard. Overpass query for
  `surveillance:type=ALPR` within 25 km of a 5 km grid point, sealed cache
  (`companion_alpr`), fix pacing by distance to the nearest camera and power
  tier. Tuning in `config/alpr.json`.
- **Open:** device test of fix rate at driving speed, speech delay and
  battery per hour; compass heading on foot; a "last warnings" list on the
  guard screen.

## F14. Unknown trackers (P3)

Warn when someone else's Bluetooth tracker (AirTag, Find Hub, SmartTag,
Tile, DULT tags) seems to be moving with you, as Android does only with
Google Play services.

- **Acceptance:** passive only (no connection unless the person asks a tag
  to play its sound); a tag that stays put never alerts; tags near their
  owner are skipped; location is used only while a tag is around; nothing
  heard leaves the device; runs under the security guard and its battery
  rules.
- **Status:** implemented (ADR-0026, [trackers.md](trackers.md)). Runs as
  the guarded feature `trackers`; alerts after 3 places, 500 m and 30
  minutes; **⚙ Settings › Unknown trackers** shows suspects with play sound
  (DULT tags) and ignore. Tuning in `config/trackers.json`.
- **Open:** device test of screen-off scanning, controller batching and
  battery cost on the R1; play sound on real tags; better linking of
  SmartTag address changes.

## F15. Report a camera (P3)

Photograph a surveillance camera, especially a licence plate reader (ALPR);
Claude says what it is; the person posts a public OpenStreetMap note at
their location, so mappers can add it to the map.

- **Acceptance:** nothing is posted without a deliberate confirmation of the
  exact text shown; Claude never gets the location and OpenStreetMap never
  gets the photo; unsure answers need the person's own words; a rough or
  missing fix blocks posting; open camera notes nearby are shown first; no
  account or personal detail in the repo or the request.
- **Status:** implemented (ADR-0021, [camera-report.md](camera-report.md)).
  Open **⚙ Settings › Report a camera**, hold PTT to photograph, hold PTT
  again to add your words, press the wheel and then PTT to post. Notes are
  anonymous. Tuning in `config/camerareport.json`.
- **Open:** device test of camera and GPS accuracy at street distance; a
  signed-in mode (OAuth 2) for moderation zones; a shortcut from Look; the
  compass heading as a `camera:direction` hint.

## F18. Hotel room check (P3)

Check a hotel room or rental for likely hidden cameras and for fake Wi-Fi
that copies the hotel's network, then hear Claude explain what was found.

- **Acceptance:** one press runs the check in under 15 s; it stays
  passive (an ordinary Wi-Fi scan and the standard multicast discovery any
  phone sends; no port scans, no connections to devices); findings show strongest first
  with their reasons; Claude's explanation never receives MAC or IP
  addresses, and network names only when allowed; nothing keeps running
  after the check.
- **Status:** implemented (ADR-0024, [roomcheck.md](roomcheck.md)).
  **⚙ Settings › Room check**, then PTT or **Check this room**. Flags
  camera makers' access points, camera set-up hotspots, devices on the
  joined network that offer video or call themselves cameras, and
  look-alike networks. Lists and patterns in `config/roomcheck.json`.
- **Open:** device test of scan results and multicast on the GSI; hotel
  networks that isolate clients; ONVIF WS-Discovery listening.

## F17. Panic and duress button (P2)

Alert people you trust, with your location, without looking at the screen.
The R1 is data-only, so this never calls or texts anyone, emergency
services included, and says so on every panic screen.

- **Acceptance:** five quick PTT presses start a cancellable countdown on any
  screen; nothing is sent if cancelled; the alert reaches every reachable
  contact over data with a location when one is available and keeps retrying
  offline; ending needs the safe PIN when set; the duress PIN looks the same
  on the device but tells contacts and keeps updating in secret; contacts and
  PINs never leave the device except as alerts.
- **Status:** implemented (ADR-0023, [panic.md](panic.md)). Set up in
  **⚙ Settings › Panic button**: ntfy topics or JSON webhooks as contacts, a
  message, optional safe and duress PINs, optional wipe of the launcher's
  data on duress, and a test message. Policy in `config/panic.json`.
- **Open:** device test of the trigger with the screen off, vibration and
  location with the screen off; a way to trigger from the dock; tying it to
  the security features' master switch if one lands.

## F16. Photo privacy guard (P2)

Faces and number plates are hidden on the device before a photo leaves it,
and the camera stays off in saved places marked sensitive.

- **Acceptance:** no Look photo reaches Claude, the offline queue or history
  without passing detection; a photo that cannot be checked is dropped;
  detection uses no Google services; inside a marked place the camera does
  not open; nothing runs in the background.
- **Status:** implemented (ADR-0022, [privacy.md](privacy.md)). YuNet face
  and LPD-YuNet plate models from the OpenCV model zoo run with ONNX Runtime
  on the CPU, downloaded on first use and pinned by SHA-256. Places saved for
  reminders are marked under **⚙ Settings › Privacy guard**; the camera (and
  optionally the microphone) refuses to start inside them. Tuning in
  `config/privacy.json`.
- **Open:** device test of detection speed and accuracy on the R1 camera;
  US plates (the plate model was trained on Chinese plates); screens and
  documents; marking a place without saving a reminder place first.
