# ADR-0023: A data-only panic and duress button

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

F17 asks for a panic button: a way to tell people you trust that you need
help, with your location, from a device you can reach without looking. The
R1 shapes the answer more than usual:

1. **It cannot call or text.** The modem is data-only LTE (ADR-0018): no
   voice calls, no SMS, and so no 911, 112 or 999, and no text-to-911. Any
   alert travels as data to something the user set up, and the user must
   never be left thinking help has been called.
2. **False alarms are costly.** The PTT button is pressed all day, the R1
   lives in pockets and bags, and an alert that cries wolf gets ignored.
3. **Someone may be watching.** A panic button is most needed when another
   person may take the device and demand the alert be stopped. A duress PIN,
   one that looks like "cancel" but is not, is the usual answer.
4. **Wiping is risky.** A real factory reset needs device-admin rights
   (deprecated for ordinary apps) and would erase the OS setup the user
   flashed by hand. The MediaTek boot ROM already lets anyone with the device
   and a cable read its flash (see [security.md](../security.md)), so a wipe
   is a privacy measure for a short window, not a guarantee.
5. **No Google** (ADR-0006): no Play services, no Firebase push, no Google
   Maps links.

## Decision

- **Data only, said plainly.** The countdown, the alert screen and the setup
  page all say: "This does not call 911 or any emergency service. It only
  sends a data message to your own contacts." Every message contacts receive
  says no emergency service was contacted, and the JSON body carries
  `"emergencyServicesContacted": false`.
- **Two delivery channels, both HTTPS POST.** An **ntfy** topic (ntfy.sh or
  self-hosted, optional access token): plain text with `Title`, `Priority`
  (`urgent` for the alert and duress), `Tags` and `Click` (the map link)
  headers, so a contact only needs the free ntfy app. A **JSON webhook** for
  anything else (Home Assistant, n8n, your own server) with a small,
  versioned body. HTTPS only, certificate checks on, redirects never
  followed. Contacts, URLs and tokens are entered on the device and never in
  configuration.
- **Trigger.** Five presses of PTT within three seconds (`triggerPresses`
  4 to 10, `triggerWindowMs`), watched for the whole app, so it works on any
  screen. Nobody presses five times by accident; long and double presses,
  which other features use, never count. Touching the wheel resets the count.
  Setup also has a "Start a real alert" button.
- **Countdown before anything is sent.** Five seconds by default
  (`countdownSeconds`), a red full-screen count with a vibration tick each
  second. A wheel press, the Cancel button or Back cancels and nothing is
  sent.
- **Sending.** The first alert goes at once, with a location only if one
  arrives within three seconds; satellite fixes can take a minute, and the
  alert must not wait. A location update follows right away if the first
  had none, then every `updateIntervalSeconds` until the user ends the
  alert or `maxDurationMinutes` passes (an "updates stopped" message then
  says it was never marked safe). Each contact gets its own lane, so a
  server that is down never holds up the others. A lane retries with
  exponential backoff while offline; a waiting location update is replaced
  by a newer one, while the alert, duress, safe and expired messages are
  kept until delivered or refused (4xx other than 408, 425 and 429). Every
  message carries the alert ID and a sequence number, so receivers can spot
  gaps. Map links use OpenStreetMap by default (`mapUrlTemplate`).
- **Ending: safe and duress PINs.** "I'm safe" needs the safe PIN when one is
  set, or a confirmation when not. The duress PIN, which needs a safe PIN and
  must differ from it, gives exactly the same screen and message on the
  device. Contacts are told the alert was cancelled under duress, and
  location updates continue in secret until the safe PIN is entered or the
  maximum duration passes. Nothing on the device tells the two apart: both
  PINs always cost two hash checks, the notification turns neutral, the
  setup page offers **End an alert** whenever a safe PIN is set (a correct
  PIN with nothing running also answers "Alert ended"), setup can still be
  saved, and a new trigger counts down and alerts as usual. Five wrong PINs
  lock the check for 30 seconds.
  PINs are 4 to 8 digits, stored as PBKDF2-HMAC-SHA256 hashes with their own
  salt inside the sealed store.
- **Wipe on duress, off by default.** When turned on, the duress PIN also
  runs every store's own clear: history and the offline queue, captures and
  their destinations, places, tool servers, the GitHub token, the calendar
  account and, last, the API key. Most of these destroy their Keystore key,
  so nothing written before can be read back. It is not a factory reset: the
  OS and other apps are left alone, and the panic store is untouched so the
  alert keeps going.
- **Storage.** One AES-GCM blob in `noBackupFilesDir` under its own Keystore
  alias (`companion_panic`), as for places (ADR-0017): setup plus the alert
  in progress, so a restarted launcher resumes it. A restart sends the first
  alert to everyone again (which contacts had it is not tracked; a repeat
  beats a gap), then any duress message not yet delivered. An ended alert
  stays stored with the closing message it still owes until every lane has
  sent it, so a restart sends that too.
- **Staying alive.** While an alert runs, including a hidden duress alert,
  and until its closing message is out, a sticky foreground service of type
  `location` (when location is allowed and Android lets it start) and
  `dataSync` keeps the process up and location working with the screen off.
  A restart by the system falls back to `dataSync` alone.
  `ACCESS_BACKGROUND_LOCATION` is never asked for. Its notification names the
  alert only while the alert screen does.
- **Discreet mode** (`discreet`, off by default): no vibration, a dark
  countdown, no alert screen once sent, and a notification that says only
  "Working in the background". The alert is ended from Settings › Panic
  button.
- **Layers.** `PanicButton`, `PanicDelivery`, `PanicMessages`,
  `panicPresses` and `DuressWipe` are pure Kotlin in `:domain`, behind the
  ports `PanicStore`, `PanicSender`, `PinHasher` and `PanicFeedback`. The
  sender, hasher and sealed store are in `:data`, the file store in
  `:data-android`, vibration in `:hardware`, the screens in `:feature-panic`,
  and the service and wiring in `:app` (`PanicModule`).

```mermaid
stateDiagram-v2
    [*] --> NotSetUp
    NotSetUp --> Idle: contact added
    Idle --> CountingDown: 5 PTT presses or Start
    CountingDown --> Idle: wheel, Cancel or Back
    CountingDown --> Active: countdown ends, alert sent
    Active --> Active: location update every interval
    Active --> Idle: safe PIN, contacts told safe
    Active --> HiddenDuress: duress PIN, contacts told duress
    HiddenDuress --> HiddenDuress: updates continue in secret
    HiddenDuress --> Idle: safe PIN
    Active --> Idle: max duration, contacts told updates stopped
    HiddenDuress --> Idle: max duration
```

## Consequences

- Someone with the user's trust gets a loud, located alert in seconds on any
  phone with the ntfy app, or in any home automation system, with no account
  or Google service.
- Help depends on the R1 having data and on a contact acting. The UI and the
  messages say so; docs/panic.md tells users to test with **Send a test
  message** and to keep a phone for real emergencies.
- A public ntfy.sh topic is as secret as its name. The guide says to use a
  long random topic or a self-hosted server with an access token.
- The duress PIN protects against someone watching the screen, not against
  forensic analysis of the device. Wipe on duress is visible: without its
  API key the launcher returns to its first-run screen.
- Android 14 lets the foreground service start only while the launcher is
  visible, so an alert triggered with the screen off runs unprotected until
  the launcher is next shown.
- Unverified on the R1: whether PTT presses reach the launcher with the
  screen off, vibration strength, and location with the screen off on the
  GSI. If the screen must be on, the trigger needs a wake first.
- The trigger is watched app-wide, so a screen that uses PTT (the
  walkie-talkie, for one) may still react to the first presses before the
  countdown covers it.

## Alternatives considered

- **SMS or a call to emergency services.** Impossible: the modem is
  data-only and there is no voice or SMS stack.
- **Android's Emergency SOS (five power presses).** Built to dial an
  emergency number, which this device cannot do, and not reachable from an
  app.
- **Signal, WhatsApp or Telegram.** No supported way to send from a
  third-party app without the user's account and phone number on the device;
  a webhook bridge (for example signal-cli REST behind Home Assistant) works
  through the JSON channel instead.
- **Email.** Needs the user to press Send (ADR-0013), which is exactly what
  a panic button cannot ask for.
- **Long press or double press as the trigger.** Both already have meanings
  (walkie-talkie, Duet pager), and a long press is easy to make by accident.
- **No countdown.** Fastest, but every pocket press would be a real alert.
- **Device-admin factory reset on duress.** Needs device-admin rights that
  Android discourages for ordinary apps, would erase the hand-flashed OS
  setup, and adds little given the boot ROM exposure. Clearing the
  launcher's own data covers what the launcher knows.
- **Waiting for a satellite fix before the first alert.** More useful
  location, but a minute of silence at the worst moment.
