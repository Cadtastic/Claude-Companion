# Configuration

Everything specific to a person or a device is configuration. Nothing in
source code should need editing to run Companion on your own R1.

> **Status:** implemented by the launcher skeleton (M2). Keys, modes and
> integrations load from `config/*.json`; the on-device settings screen that
> edits layer 3 arrives with the features that need it.

## Layers

Settings resolve in this order; later layers win:

1. **Built-in defaults** in source (safe, generic values).
2. **Repo defaults** in `config/*.json` (committed, non-secret, shared by
   everyone who forks).
3. **On-device settings** edited in the launcher's settings screen and stored
   with DataStore. These never leave the device.

Secrets are never part of layers 1 or 2.

## Secrets

| Secret | Where it lives | How to set it |
|--------|----------------|---------------|
| Anthropic API key (optional, [ADR-0030](adr/0030-optional-api-key.md)) | Android Keystore-encrypted storage on the device | First-run setup, or **⚙ Settings › Claude API key** to add, replace or remove it |
| Voice capture webhook URL, webhook token and email address | Same as above, under their own key | **Note** → **Setup** on the device ([Voice capture](#voice-capture)) |
| Dock calendar URL, username and password | Android Keystore-encrypted storage on the device, separate key | **⚙ Settings › Debug screen › Calendar** ([dock.md](dock.md#set-up-a-calendar)) |
| Tool server addresses, tokens and per-tool permissions | Same as above, under their own key | **⚙ Settings › Set up tools** ([Your tools](#your-tools)) |
| Dev pager GitHub token | Android Keystore-encrypted storage on the device, separate key | **Dev** › **Set up**, or **⚙ Settings › Debug screen › Dev pager setup** ([dev-pager.md](dev-pager.md#set-it-up)) |
| Panic contacts (URLs, tokens), message, and safe and duress PIN hashes | Android Keystore-encrypted storage on the device, separate key | **⚙ Settings › Panic button** ([panic.md](panic.md#set-it-up)) |

- Never put keys in `gradle.properties`, `local.properties`, `BuildConfig` or
  source. They are excluded from Android backups.
- Create a key at the [Anthropic Console](https://console.anthropic.com/) and
  revoke it there if the device is lost.

## Hardware key map

`config/keymap.json` maps raw Android key codes to Companion events. Defaults
are filled in after the first device capture (milestone M1). Override per
device in Settings → Hardware, which includes a "press a button" capture tool.

```json
{
  "ptt":        { "keyCode": "KEYCODE_TBD" },
  "wheelUp":    { "keyCode": "KEYCODE_VOLUME_UP" },
  "wheelDown":  { "keyCode": "KEYCODE_VOLUME_DOWN" },
  "wheelPress": { "keyCode": "KEYCODE_TBD" },
  "doublePressWindowMs": 350,
  "longPressMs": 500
}
```

Community reports say the wheel arrives as volume keys on the GSI; PTT is
unconfirmed.

`KEYCODE_TBD` (or an empty string) means "not mapped yet". Each key code can
be bound to one button only: if an on-device override would bind a code that
another layer already gives to a different button, the whole override is
rejected and logged. Unmap the other button in the same override. A key code can be
given by name (`KEYCODE_CAMERA`) or by number (`27`). To find a button's code,
open the launcher's debug screen and press the button: **Last key** shows its
name and number.

## Modes and models

`config/modes.json` defines the modes shown on the mode dial (F3), in dial
order. Model IDs are plain strings, so new Claude models need no code change.
The repo ships **Quick**, **Deep**, **Coder** and **Coach**; replace them
with your own.

```json
{
  "defaultMode": "quick",
  "modes": [
    { "id": "quick", "name": "Quick", "model": "claude-sonnet-5-5", "systemPrompt": "Answer briefly; the screen is tiny.", "speak": true },
    { "id": "deep",  "name": "Deep",  "model": "claude-opus-5-5",   "systemPrompt": "Think carefully, then answer concisely.", "speak": true }
  ]
}
```

| Field | Required | Meaning |
|-------|----------|---------|
| `id`, `name` | yes | Stable ID and the label on the dial. |
| `model` | yes | Any Claude model ID. |
| `systemPrompt` | no | Empty means none. |
| `speak` | no | Read answers aloud (default `true`). |
| `effort` | no | `low`, `medium`, `high`, `xhigh` or `max`; omitted uses the model's default. |
| `maxTokens` | no | Answer length cap (default 64000). |
| `refusalFallback` | no | Retry a refused request on a fallback model server-side (default `true`). Set `false` for models without fallback support. |

A layer that lists `modes` replaces the whole list, so your fork's modes are
exactly the ones you wrote.

`defaultMode` is used until a mode is picked on the dial. The pick is stored
on the device (only its ID) and survives restarts; if you later remove that
mode from the config, the dial falls back to `defaultMode`.

## Speech

Set in `config/speech.json` (ADR-0009). Speech is recognised on the device
with [Vosk](https://alphacephei.com/vosk/); audio never leaves the R1.

```json
{
  "sttEngine": "vosk",
  "modelUrl": "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
  "modelSha256": "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498",
  "maxListenMs": 60000,
  "ttsEngine": "",
  "ttsRate": 1.0
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `sttEngine` | `none` if the file is missing | `vosk` for on-device recognition, `none` to turn speech input off. |
| `modelUrl` | small US English model | HTTPS URL of a zipped Vosk model. Pick another language from the [Vosk model list](https://alphacephei.com/vosk/models). |
| `modelSha256` | hash of the default model | SHA-256 of that zip. Required: a download that doesn't match is rejected. |
| `maxListenMs` | `60000` | Longest capture, so a stuck button never records forever. |
| `ttsEngine` | empty (system default) | Package name of the text-to-speech engine to use. |
| `ttsRate` | `1.0` | Speech rate, from `0.25` to `4.0`. |

**Changing language or model.** Download the zip, run `sha256sum` on it, and
put the URL and hash in `config/speech.json` (or an on-device override). The
launcher downloads the new model on the next press and deletes the old one.
Models are stored in the app's no-backup storage and are not part of backups.

**First run.** The model (about 40 MB for the default) downloads the first
time the talk screen opens; the status line shows progress. If the download
fails, tap **Retry speech model download**.

**Text-to-speech engine.** The de-Googled OS ships without one. Install an
open-source engine from F-Droid, such as RHVoice or eSpeak NG, then pick it in
Android Settings → Accessibility → Text-to-speech output, or put its package
name in `ttsEngine` (`adb shell pm list packages` lists package names). With
no engine installed, answers are shown but not spoken.

**Microphone.** The launcher asks for microphone access the first time the
talk screen opens. Allow it "while using the app".

## History

`config/history.json` controls how much conversation history the launcher
keeps. The R1 is a low-trust device ([security.md](security.md)), so the
defaults keep little. History is encrypted on the device with a Keystore key
and never leaves it ([ADR-0011](adr/0011-encrypted-conversation-history.md)).

```json
{
  "persist": true,
  "retentionDays": 7,
  "maxMessagesPerConversation": 100,
  "storeImages": false
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `persist` | `true` | Save history to the device. `false` keeps it in memory only, so it is gone when the launcher restarts, and deletes what was saved. |
| `retentionDays` | `7` | Messages older than this are deleted (1 to 365). |
| `maxMessagesPerConversation` | `100` | Older messages beyond this count are deleted (2 to 10000). |
| `storeImages` | `false` | Save camera images with the history. When off, a saved message shows `[image not saved]` in place of the picture. |

Changes take effect at once, including on-device overrides. Clearing history
deletes every message and destroys the encryption key.

## Display

Set in `config/display.json`. The launcher's text size is its own setting:
it replaces Android's font size inside the launcher, so the system font size
neither adds to it nor changes it, and changing the launcher's size never
touches the rest of Android. Layout sizes still follow the screen density.

| Field | Default | Notes |
|-------|---------|-------|
| `textScale` | `1.3` | Text size until one is picked on the device, as a multiple of Material's own size. A value that is not one of `textScaleSteps` uses the nearest step. |
| `textScaleSteps` | `[1.0, 1.15, 1.3, 1.5, 1.75, 2.0]` | The sizes **⚙ Settings › Text size** steps through with **A−** and **A+**, smallest first, each between 0.5 and 3.0. A layer that lists steps replaces the whole list. |

The same file lays out the home screen and Android's system bars
(ADR-0028):

| Field | Default | Notes |
|-------|---------|-------|
| `homeButtons` | `["look", "note", "duet", "dev", "settings"]` | The home screen's buttons, in grid order. Ids: `look`, `note`, `duet`, `dev`, `dock`, `settings`. Must include `settings` and must not repeat one. `look` is hidden while no API key is set. A layer that lists buttons replaces the whole list. |
| `homeColumns` | `2` | Columns in the button grid, 1 to 4. The grid scrolls when the buttons don't fit. |
| `systemBars.hideNavigationBar` | `true` | Hides Back, Home and Recents inside the launcher. Swipe up from the bottom edge to show them for a moment. |
| `systemBars.hideStatusBar` | `false` | Hides the clock and status icons the same way (swipe down from the top). |

With nothing on screen the buttons fill it. While Claude is listening,
answering or showing an answer, an error or a notice, they fold into the
**☰** menu; **Clear screen** there, or Back, brings the grid back.

The size picked on the device is kept in the settings DataStore and survives
restarts. **Use default size** forgets it, so `textScale` applies again. If
the steps change and the picked size is no longer one of them, the nearest
step is used.

| Setting | Default | Notes |
|---------|---------|-------|
| Screen density | 200 | Set with `adb shell wm density <value>`; documented in [flashing.md](flashing.md). Changes layout and text together, for every app. |
| Dock mode on charge | on | `activateOnCharge` in `config/dock.json` ([Dock](#dock)) |
| Dock dim schedule | dim after 60 s, night 22:00 to 07:00 | `dimming` in `config/dock.json` ([Dock](#dock)) |
| Motion gestures | on | F4, see [Gestures](#gestures) |

## Integrations

Set in `config/integrations.json` (`duetBrowserPackage`, `duetUrl`,
`duetNotificationOrigin`, `proxyBaseUrl`, `duetOpenAs`).

| Setting | Default | Notes |
|---------|---------|-------|
| Duet browser package | IronFox's package name | Browser that opens Duet and whose notifications the pager reads (F5, ADR-0007). |
| Duet URL | `https://claude.ai/duet` | Opened by the Duet handoff. |
| Duet opens as | `panel` | `panel`: a Custom Tab, the browser's own page in a panel over the launcher (Back returns). `browser`: the full browser. A browser without Custom Tabs opens the page normally either way (ADR-0029). |
| Duet notification origin | `claude.ai` | Only browser notifications whose reported site is exactly this host become pager cards; `*.claude.ai` also accepts subdomains. `*` accepts every alert from the browser; see [duet-pager.md](duet-pager.md#configuration). |
| Proxy base URL | empty (direct API) | Optional API proxy, see ADR-0004. Not needed for tools (ADR-0016). |
| Voice capture target | none | F9 |
| Calendar source | none | Set in `config/dock.json` or **⚙ Settings › Debug screen › Calendar** ([Dock](#dock)). |

## Camera

`config/camera.json` configures the camera used by Look (F2, ADR-0010).

```json
{
  "lens": "auto",
  "extraRotationDegrees": 0,
  "maxLongEdgePx": 1568,
  "jpegQuality": 85,
  "motor": {
    "sysfsPath": "/sys/devices/platform/step_motor_ms35774/orientation",
    "raisedValue": "180",
    "stowedValue": "90"
  }
}
```

| Setting | Default | Notes |
|---------|---------|-------|
| `lens` | `auto` | `auto` (back, else front, else any camera), `back` or `front`. |
| `extraRotationDegrees` | `0` | Clockwise correction, `0`/`90`/`180`/`270`, for a rotating module whose picture comes out turned. |
| `maxLongEdgePx` | `1568` | Long edge of the photo sent to Claude, 200 to 2576. Raise towards 2576 for small print on models with high-resolution vision; larger costs more tokens and upload time. |
| `jpegQuality` | `85` | 1 to 100. |
| `motor.sysfsPath` | R1 motor node | Empty turns motor control off. Must be under `/sys/`. The launcher never runs `su`; it only writes the node if your setup allows it. |
| `motor.raisedValue` / `stowedValue` | `180` / `90` | Values written to face out and to stow (point down). |

## Look

`config/look.json` sets the questions the wheel cycles through on the Look
card, and which mode answers them.

```json
{
  "modeId": "",
  "prompts": [
    { "id": "describe", "label": "What is this?", "question": "What am I looking at? Answer in two or three sentences." },
    { "id": "read", "label": "Read it", "question": "Read out all the text you can see, exactly as written." }
  ]
}
```

- `modeId` names a mode from `modes.json`; empty uses the mode picked on the
  mode dial (F3).
- A layer that lists `prompts` replaces the whole list. `label` is what the
  card shows; `question` is what Claude receives with the photo.

## Gestures

`config/gestures.json` configures the motion gestures (F4, ADR-0012).

```json
{
  "faceDownQuiet": true,
  "silenceNotifications": true,
  "pickUpShowsHome": true,
  "samplingPeriodMs": 200,
  "maxReportLatencyMs": 0,
  "settleMs": 1000,
  "faceDownToleranceDegrees": 30,
  "pickUpTiltDegrees": 25,
  "pickUpShakeMs2": 2.5,
  "pickUpMinRestMs": 5000,
  "pickUpConfirmMs": 600,
  "pauseInBatterySaver": true
}
```

| Setting | Default | Notes |
|---------|---------|-------|
| `faceDownQuiet` | `true` | Face-down stops and mutes spoken answers until the device is turned over. |
| `silenceNotifications` | `true` | While face-down, also turn on Do Not Disturb (priority only, so alarms still ring). Needs **Allow Do Not Disturb** on the debug screen once. Never overrides a mode you set yourself. |
| `pickUpShowsHome` | `true` | Picking the device up after a rest returns to the home card. |
| `samplingPeriodMs` | `200` | Time between sensor samples, 20 to 1000. Slower saves battery but reacts later. |
| `maxReportLatencyMs` | `0` | Lets the sensor hub batch samples for up to this long (0 to 10000). Saves power on hardware that supports batching, at the cost of slower reactions. |
| `settleMs` | `1000` | How long the device must lie still to count as resting or face-down. At least `samplingPeriodMs`. |
| `faceDownToleranceDegrees` | `30` | How far from flat, screen down, still counts as face-down (1 to 89). |
| `pickUpTiltDegrees` | `25` | Tilt from the resting position that counts as a lift (2 to 90). |
| `pickUpShakeMs2` | `2.5` | Jolt, in m/s², that counts as a lift (up to 20). |
| `pickUpMinRestMs` | `5000` | Rest needed before a lift counts as a pick-up, so carrying the device does not keep jumping home. |
| `pickUpConfirmMs` | `600` | How long a lift must last without turning face-down before it counts as a pick-up (0 to 5000). |
| `pauseInBatterySaver` | `true` | Switch gestures off, and lift any quiet they set, while the [power policy](#power) is in its saver or critical tier (system battery saver on, or battery at or below `saverBelowPercent`). |

With `faceDownQuiet` and `pickUpShowsHome` both `false`, the accelerometer is
never registered. Gestures only run while the launcher is on screen, so they
cost nothing with the screen off.

## Voice capture

`config/capture.json` turns sinks on and tunes how Claude organises a
capture (F9, [ADR-0013](adr/0013-voice-capture-and-sinks.md)). It holds no
destinations: those are personal and are entered on the device.

```json
{
  "modeId": "",
  "instructions": "",
  "sinks": ["local"],
  "localMaxCaptures": 200,
  "includeTranscript": false,
  "maxTokens": 4096,
  "maxListenMs": 180000
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `modeId` | empty (default mode) | Mode whose model and effort organise captures. Its system prompt is not used. |
| `instructions` | empty | Extra guidance for Claude, such as "Write in German" or "Use the tags work, home, errands". |
| `sinks` | `["local"]` | Any of `local`, `webhook`, `email`, in the order they are tried. A layer that lists sinks replaces the whole list. |
| `localMaxCaptures` | `200` | Size of the on-device list; the oldest captures drop off. Up to 2000. |
| `includeTranscript` | `false` | Also send the raw transcript to the webhook and email sinks. The local list always keeps it. |
| `maxTokens` | `4096` | Cap on Claude's answer (also capped by the mode's `maxTokens`). |
| `maxListenMs` | `180000` | Longest ramble (3 minutes). Listening stops there even if PTT is still held; what was heard is kept. |

**Setting destinations.** Open **Note**, then **Setup**, and enter the
webhook URL (must be `https://`), an optional token, and the email address.
They are encrypted with a Keystore key and excluded from backups. To type
them from a computer, tap a field and use
`read -rs V && adb shell input text "$V"; unset V`. A sink that is on but has
no destination shows "not set up" and the capture stays on the device.

**Webhook body.** Sent as `POST` with `Content-Type: application/json` and,
if a token is set, `Authorization: Bearer <token>`. Any `2xx` reply counts as
delivered. Redirects are not followed.

```json
{
  "source": "claude-companion",
  "version": 1,
  "id": "4f6c…",
  "createdAt": "2026-12-18T09:30:00Z",
  "structured": true,
  "transcript": null,
  "items": [
    { "kind": "task", "title": "Call the plumber", "details": "about the kitchen sink", "due": "Friday", "tags": ["home"] }
  ]
}
```

`kind` is `task` or `note`. `due` is in the speaker's words, or `null`.
`structured` is `false` when Claude could not organise the ramble and the
whole transcript arrived as one note.

**Email.** Opens your mail app with the capture filled in; you press Send.
The de-Googled OS has no mail app, so install one first (for example K-9 Mail
or Thunderbird from F-Droid).

## Network

`config/network.json` controls behaviour on mobile data and offline (F7,
[ADR-0018](adr/0018-cellular-data-saver-and-offline-queue.md),
[cellular.md](cellular.md)). Nested sections override field by field.

```json
{
  "dataSaver": "auto",
  "requireValidated": true,
  "saver": {
    "maxLongEdgePx": 1024,
    "jpegQuality": 75,
    "modeId": "",
    "downloadSpeechModel": false
  },
  "outbox": {
    "queueQuestions": true,
    "queueLook": true,
    "retryCaptures": true,
    "maxItems": 30,
    "maxPhotos": 5,
    "maxAgeHours": 48,
    "maxAttempts": 8,
    "retryDelayMs": 15000,
    "maxRetryDelayMs": 900000
  }
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `dataSaver` | `auto` | `auto` saves data on metered networks, while roaming, or with Android's Data Saver on; `always` or `never` force it. |
| `requireValidated` | `true` | Count a network as online only after Android's connectivity check passed (so a captive portal is offline). Turn off if the OS has that check disabled. |
| `saver.maxLongEdgePx` | `1024` | Look photo size while saving data. Never larger than `camera.maxLongEdgePx`. |
| `saver.jpegQuality` | `75` | Look photo quality while saving data. Never higher than `camera.jpegQuality`. |
| `saver.modeId` | empty | Mode that becomes the default mode while saving data (used where no mode is pinned or picked on the dial). Empty keeps the default mode. |
| `saver.downloadSpeechModel` | `false` | Allow the speech model download (tens of MB) while saving data. Otherwise it waits for Wi-Fi. |
| `outbox.queueQuestions` | `true` | Keep walkie-talkie questions asked offline and ask them once online. |
| `outbox.queueLook` | `true` | Keep Look photos and questions taken offline. Off keeps photos off the device entirely. |
| `outbox.retryCaptures` | `true` | Organise voice captures made offline later, and retry the webhook. |
| `outbox.maxItems` | `30` | Most items waiting at once (up to 500). New items beyond this are refused, never older ones dropped. |
| `outbox.maxPhotos` | `5` | Most Look photos waiting at once. |
| `outbox.maxAgeHours` | `48` | Items older than this are dropped unsent. |
| `outbox.maxAttempts` | `8` | Failed sends before an item is dropped. Lost connections and API key problems don't count. |
| `outbox.retryDelayMs` | `15000` | First wait after a failed send; doubles each time. A network change retries at once. |
| `outbox.maxRetryDelayMs` | `900000` | Longest wait between retries (15 minutes). |

## Dock

`config/dock.json` configures desk dock mode (F6, [dock.md](dock.md)).
Nested sections override field by field.

```json
{
  "activateOnCharge": true,
  "exitOnUnplug": true,
  "clock": "system",
  "calendar": { "source": "none", "lookaheadHours": 24, "refreshMinutes": 15, "maxEvents": 3 },
  "brief": {
    "enabled": true,
    "modeId": "",
    "prompt": "You write a glanceable brief for a small desk display. ...",
    "refreshMinutes": 60,
    "maxTokens": 300,
    "shareEventDetails": true,
    "shareDuetDetails": true
  },
  "dimming": {
    "keepScreenOn": true,
    "dimAfterSeconds": 60,
    "dimBrightness": 0.15,
    "nightStart": "22:00",
    "nightEnd": "07:00",
    "nightBrightness": 0.02
  }
}
```

| Setting | Default | Notes |
|---------|---------|-------|
| `activateOnCharge` | `true` | Open the dock when a charger connects, from an idle walkie-talkie screen. |
| `exitOnUnplug` | `true` | Close it again on disconnect, if charging opened it. |
| `clock` | `system` | `system`, `12h` or `24h`. |
| `calendar.source` | `none` | `none`, `ics` or `caldav`. The URL and credentials are never in this file: enter them on the device. Choosing a source on the device overrides this value. |
| `calendar.lookaheadHours` | `24` | 1 to 168. |
| `calendar.refreshMinutes` | `15` | 5 to 1440; only while the dock is showing. |
| `calendar.maxEvents` | `3` | 1 to 10 events on screen. |
| `brief.enabled` | `true` | Off means no Claude requests from the dock. |
| `brief.modeId` | empty | Mode whose model and effort write the brief; empty uses the default mode. |
| `brief.prompt` | see file | System prompt for the brief. |
| `brief.refreshMinutes` | `60` | 15 to 1440; PTT rewrites it at once. |
| `brief.maxTokens` | `300` | Length cap for the brief. |
| `brief.shareEventDetails` | `true` | `false` sends event times only, without titles or places. |
| `brief.shareDuetDetails` | `true` | `false` sends only how many Duet requests are waiting. |
| `dimming.keepScreenOn` | `true` | Keep the screen on while docked and charging. |
| `dimming.dimAfterSeconds` | `60` | 5 to 3600 seconds without input. |
| `dimming.dimBrightness` | `0.15` | Fraction of full brightness, 0 to 1. |
| `dimming.nightStart`, `nightEnd` | `22:00`, `07:00` | `HH:mm`; may cross midnight. Empty strings turn night dimming off. |
| `dimming.nightBrightness` | `0.02` | Brightness at night once dimmed. |

## Dev pager

`config/devpager.json` configures the dev pager (F8,
[dev-pager.md](dev-pager.md)). Lists replace earlier layers as a whole;
`ask` overrides field by field. The token is never in this file.

```json
{
  "apiBaseUrl": "https://api.github.com",
  "apiVersion": "2026-03-10",
  "repos": [],
  "maxPullRequestsPerRepo": 5,
  "includeDrafts": true,
  "sessionBranchPrefixes": ["claude/"],
  "refreshMinutes": 5,
  "ask": {
    "modeId": "",
    "prompt": "You help a developer understand pull request checks on a tiny screen. ...",
    "maxTokens": 1024,
    "includeLogTail": true,
    "logTailLines": 60,
    "defaultQuestion": "Why is this failing, and how do I fix it?",
    "maxListenMs": 30000
  }
}
```

| Setting | Default | Notes |
|---------|---------|-------|
| `apiBaseUrl` | `https://api.github.com` | Must be `https://`. For GitHub Enterprise Server use `https://HOST/api/v3`. |
| `apiVersion` | `2026-03-10` | Sent as `X-GitHub-Api-Version`. |
| `repos` | empty | `owner/name` entries, up to 20. Usually set on the device (**Dev › Set up**), which overrides this list; leave it empty in a public fork. |
| `maxPullRequestsPerRepo` | `5` | 1 to 30 most recently updated open pull requests per repository. |
| `includeDrafts` | `true` | `false` hides draft pull requests. |
| `sessionBranchPrefixes` | `["claude/"]` | Branches starting with one of these get the **Claude session** badge. |
| `refreshMinutes` | `5` | 1 to 240; only while the pager is on screen. Unchanged data costs no rate limit (ETag revalidation). |
| `ask.modeId` | empty | Mode whose model and effort answer; empty uses the default mode. |
| `ask.prompt` | see file | System prompt for answers. |
| `ask.maxTokens` | `1024` | Length cap for an answer, 1 to 16000. |
| `ask.includeLogTail` | `true` | `false` sends no job log to Claude, only check names, summaries and annotations. |
| `ask.logTailLines` | `60` | 0 to 400 last lines of the failing job's log. |
| `ask.defaultQuestion` | see file | Asked on a PTT tap, or when speech input is off. |
| `ask.maxListenMs` | `30000` | Longest spoken question. |

## Location reminders

`config/reminders.json` tunes location reminders (F11,
[ADR-0017](adr/0017-location-reminders.md), [reminders.md](reminders.md)).
It holds no places: those are saved by voice on the device.

```json
{
  "enabled": true,
  "modeId": "",
  "defaultRadiusMeters": 150,
  "exitHysteresisMeters": 50,
  "maxFixAccuracyMeters": 200,
  "minIntervalMs": 30000,
  "maxIntervalMs": 900000,
  "travelSpeedKmh": 100,
  "lowBatteryPercent": 20,
  "lowBatteryIntervalFactor": 3,
  "maxPlaces": 20,
  "maxReminders": 50,
  "speak": true,
  "fixTimeoutMs": 60000,
  "maxTokens": 1024,
  "maxListenMs": 30000,
  "pauseWhenStill": true,
  "stillAfterMs": 300000,
  "stillRadiusMeters": 100
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `enabled` | `true` | Off stops the watcher and the voice flow. |
| `modeId` | empty (default mode) | Mode whose model and effort read spoken requests. Its system prompt is not used. |
| `defaultRadiusMeters` | `150` | Circle radius of a newly saved place (50 to 5000). |
| `exitHysteresisMeters` | `50` | Leaving counts only this far beyond the radius (0 to 1000). |
| `maxFixAccuracyMeters` | `200` | Fixes less accurate than this are ignored (10 to 5000). |
| `minIntervalMs` | `30000` | Shortest time between fixes, near a place (at least 10000). |
| `maxIntervalMs` | `900000` | Longest time between fixes, when every place is far away. |
| `travelSpeedKmh` | `100` | Fastest assumed travel; the interval is half the time to reach the nearest place at this speed (5 to 300). |
| `lowBatteryPercent` | `20` | At or below this, and not charging, fixes are rarer and never satellite-only. |
| `lowBatteryIntervalFactor` | `3` | How much longer the interval gets on low battery (1 to 10). |
| `maxPlaces` | `20` | Most saved places (up to 200). |
| `maxReminders` | `50` | Most waiting reminders (up to 500). |
| `speak` | `true` | Also read a firing reminder aloud, unless the device is face down. |
| `fixTimeoutMs` | `60000` | How long to wait for a fix when saving a place. |
| `maxTokens` | `1024` | Cap on Claude's answer (also capped by the mode's `maxTokens`). |
| `maxListenMs` | `30000` | Longest spoken request. |
| `pauseWhenStill` | `true` | Stop asking for fixes once the device stays put, and resume when the motion sensor says it moved ([ADR-0019](adr/0019-power-policy-and-still-pause.md)). Ignored without a significant-motion sensor. |
| `stillAfterMs` | `300000` | How long fixes must stay put before pausing (at least 60000). |
| `stillRadiusMeters` | `100` | How far fixes may wander, on top of their accuracy, and still count as staying put (10 to 1000). |

## Privacy guard

`config/privacy.json` sets the photo privacy guard (F16,
[ADR-0022](adr/0022-photo-privacy-guard.md), [privacy.md](privacy.md)). It
holds no places: those are marked on the device.

```json
{
  "redactPhotos": true,
  "redact": ["face", "plate"],
  "style": "fill",
  "marginPercent": 15,
  "faceMinScore": 0.6,
  "plateMinScore": 0.6,
  "plateTiles": true,
  "faceModel": { "url": "https://media.githubusercontent.com/…/face_detection_yunet_2023mar.onnx", "sha256": "8f23…2fa4" },
  "plateModel": { "url": "https://media.githubusercontent.com/…/license_plate_detection_lpd_yunet_2023mar.onnx", "sha256": "6d49…39c7" },
  "sensitivePlaces": true,
  "blockInSensitivePlaces": ["camera"],
  "whenLocationUnknown": "allow",
  "maxFixAgeMs": 30000,
  "fixTimeoutMs": 8000,
  "maxFixAccuracyMeters": 200
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `redactPhotos` | `true` | Find and cover `redact` regions in every photo before it is sent, queued or saved. Off sends photos as taken. |
| `redact` | `["face", "plate"]` | What to cover. |
| `style` | `fill` | `fill` (solid box) or `pixelate` (coarse mosaic, faces only; plates are always filled). |
| `marginPercent` | `15` | Grow each box by this share of its size on every side (0 to 100). |
| `faceMinScore` | `0.6` | Lowest detector score that counts as a face (0.05 to 0.99). Lower hides more, with more false alarms. |
| `plateMinScore` | `0.6` | The same for plates. |
| `plateTiles` | `true` | Also search each overlapping quarter of the photo for plates, so smaller plates are found. Four extra runs per photo. |
| `faceModel`, `plateModel` | OpenCV model zoo, 2023mar, pinned to a zoo commit | HTTPS URL and lowercase SHA-256 of each ONNX model. A file whose hash differs is rejected. The decoders expect these model families. See the committed file for the full values. |
| `sensitivePlaces` | `true` | Turn off the senses below inside saved places marked sensitive. |
| `blockInSensitivePlaces` | `["camera"]` | Any of `camera` and `microphone`. |
| `whenLocationUnknown` | `allow` | `allow` or `block` a guarded sense when there is no usable fix. |
| `maxFixAgeMs` | `30000` | Reuse a fix this recent instead of asking again. A reused fix counts as 2 m less certain per second of age. |
| `fixTimeoutMs` | `8000` | How long to wait for a fix (up to 60000). |
| `maxFixAccuracyMeters` | `200` | Fixes less accurate than this count as an unknown location (10 to 5000). |

## Power

`config/power.json` sets the power policy every feature follows
([ADR-0019](adr/0019-power-policy-and-still-pause.md),
[battery.md](battery.md)). The policy picks a tier: **normal** while
charging or above `saverBelowPercent`, **saver** at or below it (or with the
system battery saver on), **critical** at or below `criticalBelowPercent`.

```json
{
  "saverBelowPercent": 30,
  "criticalBelowPercent": 10,
  "followSystemSaver": true,
  "pauseRemindersWhenCritical": true
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `saverBelowPercent` | `30` | At or below this, and not charging, the tier is at least saver: gestures pause, location fixes are rarer and never satellite-only. |
| `criticalBelowPercent` | `10` | At or below this, and not charging, the tier is critical. Must not be above `saverBelowPercent`. |
| `followSystemSaver` | `true` | The system battery saver also means saver. |
| `pauseRemindersWhenCritical` | `true` | In critical, location reminders stop asking for fixes until the battery recovers or the charger is plugged in. |

## Room check

`config/roomcheck.json` tunes the hotel room check
([ADR-0024](adr/0024-hotel-room-check.md), [roomcheck.md](roomcheck.md)).
Fields override one by one; the three lists replace the lower layer's list
as a whole.

```json
{
  "listenMs": 6000,
  "wifiScanTimeoutMs": 10000,
  "sendDiscoveryQueries": true,
  "explainWithClaude": true,
  "shareNamesWithClaude": false,
  "modeId": null,
  "maxTokens": 700,
  "nearSignalDbm": -55,
  "videoServiceTypes": ["_rtsp._tcp", "_axis-video._tcp", "_psia._tcp"],
  "namePatterns": [
    { "label": "EZVIZ camera set-up hotspot", "regex": "^EZVIZ_", "confidence": "strong" }
  ],
  "vendors": [
    { "name": "Hikvision", "confidence": "strong", "ouis": ["00:bc:99", "04:03:12"] }
  ]
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `listenMs` | `6000` | How long to listen for mDNS and SSDP on the joined network (1000 to 60000). |
| `wifiScanTimeoutMs` | `10000` | How long to wait for a fresh Wi-Fi scan before using Android's latest results. |
| `sendDiscoveryQueries` | `true` | Send one mDNS query and one SSDP M-SEARCH (standard multicast discovery). `false` listens only and misses quiet devices. |
| `explainWithClaude` | `true` | Ask Claude to explain the findings after each check. |
| `shareNamesWithClaude` | `false` | Include network and device names in that request. MAC and IP addresses are never sent. |
| `modeId` | `null` | Mode whose model and effort explain the report; `null` uses the default mode. |
| `maxTokens` | `700` | Length limit of the explanation. |
| `prompt` | built in | System prompt for the explanation; omit to keep the built-in one. |
| `nearSignalDbm` | `-55` | At or above this signal a network is described as very close. |
| `videoServiceTypes` | RTSP, Axis, PSIA | mDNS service types that mean live video. HomeKit cameras and doorbells are always recognised. |
| `namePatterns` | see file | `label`, case-insensitive `regex` and `confidence` (`strong` or `weak`), matched against network names, device names and SSDP server strings. |
| `vendors` | see file | Maker `name`, `confidence` (`strong` for camera makers, `weak` for chip or smart-home makers) and IEEE `ouis` as `aa:bb:cc`. |

## Security guard

`config/guard.json` tunes the security guard, the master switch for
battery-heavy privacy and security features
([ADR-0020](adr/0020-security-guard-master-switch.md), [guard.md](guard.md)).
The switch position and the home rules (place, Wi-Fi names, Bluetooth
devices) are personal: they are set on the device and never belong here.

```json
{
  "enabled": true,
  "pauseWhenCritical": true,
  "pauseInSaver": false,
  "homeRadiusMeters": 150,
  "exitHysteresisMeters": 50,
  "maxFixAccuracyMeters": 200,
  "homeCheckIntervalMs": 300000,
  "awayGraceMs": 120000,
  "features": {}
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `enabled` | `true` | `false` removes the guard and every guarded feature, whatever the switch says. |
| `pauseWhenCritical` | `true` | Pause guarded features in the critical power tier ([Power](#power)). |
| `pauseInSaver` | `false` | Also pause them in the saver tier. |
| `homeRadiusMeters` | `150` | Radius given to a home marked with **Mark here as home** (50 to 5000). |
| `exitHysteresisMeters` | `50` | A fix must be this far beyond the radius, after its own error, to count as away. |
| `maxFixAccuracyMeters` | `200` | Fixes less accurate than this never change home presence. |
| `homeCheckIntervalMs` | `300000` | How often to check the home place with a low-power fix, only while Wi-Fi and Bluetooth don't already say home. At least 30000. |
| `awayGraceMs` | `120000` | How long home Wi-Fi or Bluetooth must stay gone before it no longer counts as home. |
| `features` | `{}` | Per-feature switches by feature id, for example `{ "alpr": false }`. A feature not listed is on. |

## Plate-reader alerts

`config/alpr.json` tunes plate-reader alerts (F13,
[ADR-0027](adr/0027-plate-reader-camera-alerts.md), [alpr.md](alpr.md)).
They run as the guarded feature `alpr`: the [security guard](#security-guard)
decides when, and `guard.json` `"features": { "alpr": false }` turns them
off without touching this file.

```json
{
  "enabled": true,
  "overpassUrl": "https://overpass-api.de/api/interpreter",
  "areaRadiusMeters": 25000,
  "areaGridMeters": 5000,
  "edgeMarginMeters": 5000,
  "refreshAfterMs": 604800000,
  "retryAfterMs": 1800000,
  "refreshWhenSavingData": false,
  "alertDistanceMeters": 400,
  "facingToleranceDegrees": 60,
  "aheadToleranceDegrees": 60,
  "alertWhenDirectionUnknown": true,
  "minHeadingMoveMeters": 20,
  "headingStaleMs": 60000,
  "maxFixAccuracyMeters": 50,
  "manufacturers": [],
  "speak": true,
  "notify": true,
  "units": "imperial",
  "minIntervalMs": 3000,
  "maxIntervalMs": 120000,
  "travelSpeedKmh": 110,
  "saverIntervalFactor": 2,
  "maxCameras": 5000
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `enabled` | `true` | `false` turns plate-reader alerts off, whatever the guard says. |
| `overpassUrl` | `https://overpass-api.de/api/interpreter` | Overpass API endpoint for OpenStreetMap data. HTTPS only; set a mirror or your own server. |
| `areaRadiusMeters` | `25000` | Radius of the area downloaded and cached (2000 to 100000). |
| `areaGridMeters` | `5000` | The area's centre is snapped to a grid this coarse, so the server never sees your position. `0` sends your exact position. At most half the radius. |
| `edgeMarginMeters` | `5000` | Download a new area once you are this close to the cached one's edge. Must be below radius minus grid. |
| `refreshAfterMs` | `604800000` | A cached area older than this (7 days) is refreshed. At least one hour. |
| `retryAfterMs` | `1800000` | After any download attempt, wait this long before the next. At least one minute. |
| `refreshWhenSavingData` | `false` | Also refresh a stale area while the data saver is on ([Network](#network)). A missing area is always fetched when online. |
| `alertDistanceMeters` | `400` | Warn when a camera is this close (50 to 3000). |
| `facingToleranceDegrees` | `60` | A camera faces you when its mapped direction is within this many degrees of the line to you. `180` ignores direction. |
| `aheadToleranceDegrees` | `60` | A camera is ahead when it is within this many degrees of your direction of travel. `180` ignores it. |
| `alertWhenDirectionUnknown` | `true` | Also warn about cameras with no mapped direction. |
| `minHeadingMoveMeters` | `20` | Move at least this far (and more than the fixes' error) before a direction of travel is worked out. |
| `headingStaleMs` | `60000` | Forget the direction of travel after this long without moving. |
| `maxFixAccuracyMeters` | `50` | Fixes less accurate than this are ignored. |
| `manufacturers` | `[]` | Only warn about these makers (case-insensitive, part of the name, for example `["Flock"]`). Empty means all. A layer's list replaces the one below. |
| `speak` | `true` | Read warnings aloud. |
| `notify` | `true` | Also show a notification. |
| `units` | `imperial` | `imperial` (feet, miles) or `metric` (metres, kilometres) for spoken distances. |
| `minIntervalMs` | `3000` | Shortest time between fixes, near a camera. At least 1000. |
| `maxIntervalMs` | `120000` | Longest time between fixes, when every camera is far away or none is known. |
| `travelSpeedKmh` | `110` | Fastest assumed speed; sets how soon a far camera could be reached. |
| `saverIntervalFactor` | `2` | How much longer the fix interval is in the power saver tier (1 to 10). |
| `maxCameras` | `5000` | Cameras kept per area, nearest first. |

## Panic button

`config/panic.json` sets the panic and duress button's policy (F17,
[ADR-0023](adr/0023-panic-and-duress-button.md), [panic.md](panic.md)).
Contacts, URLs, tokens, the message and PINs are never configuration: they
are entered on the device and sealed there.

```json
{
  "enabled": true,
  "triggerPresses": 5,
  "triggerWindowMs": 3000,
  "countdownSeconds": 5,
  "discreet": false,
  "updateIntervalSeconds": 120,
  "maxDurationMinutes": 60,
  "fixTimeoutMs": 20000,
  "retryDelayMs": 5000,
  "maxRetryDelayMs": 60000,
  "mapUrlTemplate": "https://www.openstreetmap.org/?mlat={lat}&mlon={lon}#map=17/{lat}/{lon}",
  "includeBattery": true,
  "maxContacts": 5
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `enabled` | `true` | Off ignores the PTT trigger. Setup, tests and **Start a real alert** still work. |
| `triggerPresses` | `5` | PTT presses that start the countdown (4 to 10). |
| `triggerWindowMs` | `3000` | The presses must all fall within this time (500 to 10000). |
| `countdownSeconds` | `5` | Time to cancel before anything is sent (0 to 60). 0 sends at once. |
| `discreet` | `false` | No vibration, a dark countdown, no alert screen once sent, and a neutral notification. |
| `updateIntervalSeconds` | `120` | Time between location updates (30 to 3600). |
| `maxDurationMinutes` | `60` | Updates stop after this long, with an "updates stopped" message (1 to 1440). |
| `fixTimeoutMs` | `20000` | How long each update waits for a location fix (1000 to 120000). The first alert waits at most 3 s. |
| `retryDelayMs` | `5000` | First retry delay for a contact that can't be reached; it doubles each time. |
| `maxRetryDelayMs` | `60000` | Longest retry delay (up to 600000). |
| `mapUrlTemplate` | OpenStreetMap | Link sent with a location; `{lat}` and `{lon}` are replaced. Must be `https://`; empty sends no link. |
| `includeBattery` | `true` | Add the battery level to messages. |
| `maxContacts` | `5` | Most contacts (1 to 20). |

## Unknown trackers

`config/trackers.json` tunes unknown tracker detection
([ADR-0026](adr/0026-unknown-tracker-detection.md), [trackers.md](trackers.md)),
a guarded feature with id `trackers` under the [security guard](#security-guard).
Ignored tags are set on the device and never belong here.

```json
{
  "kinds": ["find_my", "find_hub", "smarttag", "tile", "dult"],
  "includeNearOwner": false,
  "scanPower": "low_power",
  "scanWindowMs": 1500000,
  "scanPauseMs": 0,
  "saverScanWindowMs": 30000,
  "saverScanPauseMs": 150000,
  "reportDelayMs": 10000,
  "minRssiDbm": -90,
  "fixIntervalMs": 120000,
  "maxFixAccuracyMeters": 100,
  "maxFixAgeMs": 300000,
  "pairWindowMs": 60000,
  "placeSeparationMeters": 250,
  "minPlaces": 3,
  "minSpreadMeters": 500,
  "minFollowMs": 1800000,
  "forgetAfterMs": 7200000,
  "linkGapMs": 60000,
  "realertAfterMs": 21600000,
  "maxTracked": 300
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `kinds` | all five | Tag families to watch: `find_my`, `find_hub`, `smarttag`, `tile`, `dult`. A later layer replaces the whole list. |
| `includeNearOwner` | `false` | Also follow tags that say their owner is nearby. |
| `scanPower` | `low_power` | Scan mode in the normal power tier: `low_power` or `balanced`. |
| `scanWindowMs` | `1500000` | How long one scan runs before it is restarted (Android weakens scans that run too long). At least 5000. |
| `scanPauseMs` | `0` | Pause between scans in the normal tier. |
| `saverScanWindowMs` | `30000` | Scan length in the saver and critical tiers. At least 5000. |
| `saverScanPauseMs` | `150000` | Pause between those scans. |
| `reportDelayMs` | `10000` | Let the radio batch results this long, where it can batch on its own, in the normal tier only (short saver windows deliver at once). `0` delivers at once. |
| `minRssiDbm` | `-90` | Weaker sightings are ignored (-127 to 0). |
| `fixIntervalMs` | `120000` | Location fix interval while a tag is around (doubled, low-power, when saving battery). At least 10000. |
| `maxFixAccuracyMeters` | `100` | Less accurate fixes never count as a new place. |
| `maxFixAgeMs` | `300000` | How long after the last sighting fixes keep coming. |
| `pairWindowMs` | `60000` | A fix counts as a place a tag was at only if the tag was heard within this long of it, before or after. At most `maxFixAgeMs`. |
| `placeSeparationMeters` | `250` | A place is new when this far from every place the tag was heard before. |
| `minPlaces` | `3` | Places needed before an alert (at least 2). |
| `minSpreadMeters` | `500` | The places must spread at least this far. |
| `minFollowMs` | `1800000` | Over at least this long. |
| `forgetAfterMs` | `7200000` | A tag not heard for this long is forgotten. |
| `linkGapMs` | `60000` | How close in time an address change must be to link two addresses of one tag, plus the current scan pause. `0` never links. |
| `realertAfterMs` | `21600000` | Alert again about a tag still with you after this long. |
| `maxTracked` | `300` | Tags followed at once; the stalest are dropped first. |

## Your tools

`config/tools.json` sets the policy for F10 ([tools.md](tools.md),
[ADR-0016](adr/0016-your-own-tools-via-mcp.md)). Servers, their addresses,
tokens and per-tool permissions are never part of a layer: they are entered
on the device under **⚙ Settings › Set up tools** and stored sealed. The
switch on that screen writes `tools.enabled` to the on-device layer.

```json
{
  "enabled": false,
  "maxRoundsPerAnswer": 4,
  "confirmTimeoutSeconds": 20,
  "maxResultChars": 8000,
  "listCacheMinutes": 10,
  "trustReadOnlyHints": false,
  "speakConfirmations": true
}
```

| Key | Default | Meaning |
|-----|---------|---------|
| `enabled` | `false` | Master switch. Off means no server is contacted and Claude gets no tools. |
| `maxRoundsPerAnswer` | `4` | Tool rounds in one answer (1-16) before Claude must answer with what it has. |
| `confirmTimeoutSeconds` | `20` | How long a confirmation waits (5-120) before it counts as "no". |
| `maxResultChars` | `8000` | Longest tool result sent to Claude; longer results are cut. |
| `listCacheMinutes` | `10` | How long a server's tool list is reused (0 lists on every question). |
| `trustReadOnlyHints` | `false` | Let tools the server marks read-only and not destructive skip the question when set to Ask. |
| `speakConfirmations` | `true` | Read the question aloud when the mode speaks answers. |
| `instructions` | built-in | Text added to the system prompt when tools are offered; `""` adds nothing. |

## Report a camera

`config/camerareport.json` tunes Report a camera (F15,
[ADR-0021](adr/0021-report-a-camera-to-openstreetmap.md),
[camera-report.md](camera-report.md)). Notes are anonymous, so there is no
account to configure.

```json
{
  "enabled": true,
  "modeId": "",
  "apiBaseUrl": "https://api.openstreetmap.org/api/0.6/",
  "noteWebUrl": "https://www.openstreetmap.org/note/",
  "maxFixAccuracyMeters": 25,
  "fixTimeoutMs": 30000,
  "nearbyRadiusMeters": 50,
  "maxTokens": 1024,
  "maxListenMs": 20000,
  "confirmTimeoutMs": 30000,
  "disclosure": "Seen in person. The photo was checked with an AI assistant, and I read this note before posting it.",
  "hashtags": "#surveillance"
}
```

| Field | Default | Meaning |
|-------|---------|---------|
| `enabled` | `true` | Off blocks posting; the screen still opens. |
| `modeId` | empty (default mode) | Mode whose model and effort look at the photo. Its system prompt is not used; pick a mode with a vision-capable model. |
| `apiBaseUrl` | OSM API 0.6 | HTTPS base of an OSM API 0.6 server, ending in `/`. Use `https://master.apis.dev.openstreetmap.org/api/0.6/` to test. |
| `noteWebUrl` | OSM note page | Where a posted note can be read; its number is appended. |
| `maxFixAccuracyMeters` | `25` | Rougher fixes block posting (1 to 200). |
| `fixTimeoutMs` | `30000` | How long to wait for a fix after the photo. |
| `nearbyRadiusMeters` | `50` | Open notes this close are shown before posting (1 to 500). |
| `maxTokens` | `1024` | Cap on Claude's answer (also capped by the mode's `maxTokens`). |
| `maxListenMs` | `20000` | Longest spoken comment. |
| `confirmTimeoutMs` | `30000` | How long "post this?" waits before going back to the draft. |
| `disclosure` | see above | Line added to every note saying how it was made. Empty leaves it out (please keep it: OSM asks for honest notes). |
| `hashtags` | `#surveillance` | Last line of every note. Empty leaves it out. |

## Privacy checklist for forkers

Before you push your fork, make sure you have not committed:

- API keys or tokens, `local.properties`, keystores (`*.jks`, `*.keystore`).
- Calendar links or CalDAV credentials (they belong on the device only).
- GitHub tokens or private repository names in `config/devpager.json`. Enter
  them on the device instead.
- Device backups or images (`*.img`, `r1-stock-backup/`).
- Device identifiers (IMEI, serial, GSF ID), account emails or home locations,
  including in screenshots and `getevent` logs.
- Webhook URLs or email addresses for voice capture. Enter them on the device
  instead.
- Coordinates or names of your places. Location reminders save them on the
  device only.
- Home Wi-Fi names or Bluetooth addresses. The security guard saves them on
  the device only.

The `.gitignore` covers the file types above, but it cannot catch secrets
pasted into source or docs.
