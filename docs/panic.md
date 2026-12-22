# Panic button

The panic button sends an alert with your location to people you trust. It
is feature F17; the design is in
[ADR-0023](adr/0023-panic-and-duress-button.md).

> **It does not call 911 or any emergency service.** The R1 is data-only: it
> cannot make calls or send texts. The panic button sends a data message to
> contacts you set up, and only when the R1 has a connection. In an
> emergency, call emergency services from a phone if you can.

## How it works

```mermaid
sequenceDiagram
    actor You
    participant R1 as R1 launcher
    participant Loc as Location
    participant C as Your contacts (ntfy app or webhook)
    You->>R1: press PTT 5 times within 3 s
    R1-->>You: red countdown, vibration each second
    alt you press the wheel, Cancel or Back
        R1-->>You: cancelled, nothing sent
    else countdown ends
        R1->>Loc: quick fix (up to 3 s)
        R1->>C: EMERGENCY ALERT, your message, location, battery
        loop every 2 minutes, up to 60 minutes
            R1->>Loc: fresh fix
            R1->>C: location update
        end
        You->>R1: I'm safe (safe PIN)
        R1->>C: alert ended, safe
    end
```

- **Trigger:** press the push-to-talk button five times within three
  seconds, on any screen. Touching the wheel resets the count. You can also
  start an alert from **⚙ Settings › Panic button › Start a real alert**.
- **Countdown:** five seconds to change your mind. Press the wheel, tap
  **Cancel** or press Back and nothing is sent.
- **Alert:** every contact gets your message, a note that no emergency
  service was contacted, your location if the R1 has one (with a map link),
  and the battery level. Location updates follow every two minutes for up to
  an hour. If the R1 is offline, it keeps trying each contact until it is
  back online.
- **Ending:** tap **I'm safe** on the alert screen. If you set a safe PIN,
  you must enter it. Your contacts are told you are safe.

## Set it up

Open **⚙ Settings › Panic button**.

1. **Add at least one contact.** Two kinds are supported:
   - **ntfy push.** The simplest: your contact installs the free
     [ntfy](https://ntfy.sh) app (Android, iPhone or web) and subscribes to
     a topic, and you add the same topic URL here, for example
     `https://ntfy.sh/<long-random-name>`. Anyone who knows a public topic's
     name can read it, so use a long random name, or run your own ntfy
     server with an access token and enter the token here. Alerts arrive as
     urgent notifications that tap through to the map.
   - **Webhook.** Any HTTPS endpoint that accepts the JSON body below: a
     Home Assistant webhook automation, n8n, or your own server. That can
     fan out to anything, such as Signal through a signal-cli bridge, smart
     lights, or a family group chat.
2. **Write your message** (optional): your name and what you want people to
   do, for example who else to call. Without it a built-in text is used.
3. **Allow location** if the page offers it. Without location, alerts still
   go, saying location is not available.
4. **Send a test message.** Each contact gets a "Panic button test" and the
   page shows who received it. Do this whenever you change a contact.

Up to five contacts (`maxContacts`). Contacts, the message and PINs are kept
only on the R1, sealed with their own Keystore key, and never in
configuration or backups.

## Safe and duress PINs

Both are optional, 4 to 8 digits.

- **Safe PIN.** Ending an alert needs it, so someone who takes the R1 cannot
  simply tap **I'm safe**. Five wrong tries lock the check for 30 seconds.
- **Duress PIN** (needs a safe PIN, must be different). If someone forces you
  to stop the alert, enter this instead. The R1 shows exactly what the safe
  PIN shows: "Alert ended", the alert screen goes away, the notification
  turns neutral, and the settings page looks as it does with no alert (its
  **End an alert** box is always there once a safe PIN is set). Both PINs
  take the same time to check. In secret, your contacts get **DURESS:
  emergency alert NOT over**, and location updates continue until you enter
  the real safe PIN in **⚙ Settings › Panic button › End an alert**, or the
  hour runs out. Triggering again shows a normal countdown and alert.
- **Wipe on duress** (needs a duress PIN, off by default). The duress PIN
  also erases the launcher's own data: conversation history and the offline
  queue, voice captures and where they go, saved places, your tool servers,
  the GitHub and calendar logins, and finally the Claude API key. The alert
  keeps going. This one is visible: the launcher goes back to its first-run
  screen, as if it had just been installed, even if you never used a key. This is
  not a factory reset: Android, other apps and their
  data stay, and someone with time and a USB cable can still read the
  device's storage (see [security.md](security.md)).

## Discreet mode

Set `"discreet": true` in `config/panic.json` for no vibration, a dark
countdown, no alert screen once the alert is sent, and a background
notification that says nothing about an alert. End a discreet alert from
**⚙ Settings › Panic button**.

## What contacts receive

ntfy contacts get a notification titled **EMERGENCY ALERT**, then
**Emergency alert: location update**, and finally **Emergency alert ended:
safe**, **DURESS: emergency alert NOT over** or **Emergency alert: updates
stopped**. A sample alert:

```text
I pressed my panic button and may need help. Please try to reach me now. If you can't, consider calling emergency services for me.
This is not an emergency call: no emergency service has been contacted.
Location 51.50735, -0.12776 (within about 12 m, at 2026-12-18T07:00:00Z).
https://www.openstreetmap.org/?mlat=51.50735&mlon=-0.12776#map=17/51.50735/-0.12776
Battery 42%.
```

Webhooks get `POST` with `Content-Type: application/json` and, when you set
a token, `Authorization: Bearer <token>`:

```json
{
  "source": "claude-companion",
  "type": "panic",
  "version": 1,
  "alertId": "4b0e6a52-…",
  "event": "alert",
  "sequence": 1,
  "sentAt": "2026-12-18T07:00:00Z",
  "title": "EMERGENCY ALERT",
  "text": "I pressed my panic button and may need help. …",
  "location": {
    "latitude": 51.50735,
    "longitude": -0.12776,
    "accuracyMeters": 12.0,
    "fixedAt": "2026-12-18T06:59:58Z"
  },
  "mapUrl": "https://www.openstreetmap.org/?mlat=51.50735&mlon=-0.12776#map=17/51.50735/-0.12776",
  "batteryPercent": 42,
  "emergencyServicesContacted": false
}
```

`event` is one of `alert`, `update`, `safe`, `duress`, `expired` or `test`.
`location`, `mapUrl` and `batteryPercent` may be `null`; `safe` never
carries a location. `sequence` counts up within an alert, so a gap means a
message was lost. Answer with any 2xx. A 408, 425, 429 or 5xx is retried; any
other status counts as refused and the page shows it.

## Limits

- No connection, no alert: messages wait and retry until the R1 is online.
- If the launcher restarts mid-alert, it sends the first alert again to
  everyone (contacts may get it twice), then carries on. A safe, duress or
  expired message that had not gone out yet is sent after the restart.
- Android only lets the background service start while the launcher is on
  screen. An alert triggered with the screen off still runs, but may stop
  if Android closes the launcher before it is next shown.
- A contact must notice and act. Agree with them beforehand what to do.
- Unverified on the R1 so far: whether PTT presses reach the launcher with
  the screen off, how strong the vibration is, and location with the screen
  off on the GSI.

Settings are in [configuration.md](configuration.md#panic-button).
