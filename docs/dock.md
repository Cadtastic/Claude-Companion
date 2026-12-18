# Desk dock mode

While the R1 charges on your desk, Companion can show a glanceable screen
(F6): a large clock, your next calendar events, Duet requests waiting for
you, and a one- or two-sentence brief written by Claude.

Design and trade-offs: [ADR-0013](adr/0013-desk-dock-and-calendar.md).
Settings: [configuration.md](configuration.md#dock).

## When it appears

- **Plugging in** a charger opens the dock, but only from the walkie-talkie
  screen while nothing is being said or answered. Look, the Duet pager and
  the debug screen are never interrupted.
- **Unplugging** closes the dock again if plugging in opened it.
- Open it by hand from the debug screen (**⚙ Settings › Debug screen › Desk dock**). Leave with a wheel
  press, **Exit** or Back.
- Picking the R1 up (F4) does not leave the dock; the dock already is the
  glanceable brief.
- Turn either behaviour off with `activateOnCharge` and `exitOnUnplug`.

## Controls

| Input | Action |
|-------|--------|
| Any input or touch while dimmed | Wake the screen only |
| Wheel up / down | Move through pending Duet requests |
| PTT | Write a new brief now (or tap the brief) |
| Double PTT | Open the Duet pager (or tap the Duet line); Back returns to the dock |
| Wheel press | Leave the dock |

## What it shows

```mermaid
flowchart TB
    top["Battery and charging · Exit"]
    clock["Clock and date"]
    events["Next events<br/>(hidden when no calendar is set up)"]
    duet["Duet requests waiting<br/>(wheel moves through them)"]
    brief["Brief from Claude"]
    top --> clock --> events --> duet --> brief
```

The screen dims after `dimAfterSeconds` without input, to `dimBrightness`, or
to `nightBrightness` during night hours (22:00 to 07:00 by default). It stays
on only while the R1 is charging. While dimmed at night the brief is not
rewritten on its timer; it catches up when you wake the dock.

## How it works

```mermaid
sequenceDiagram
    participant Power as PowerMonitor
    participant App as Navigation (:app)
    participant Dock as DockDashboard
    participant Cal as CalendarSource
    participant Duet as DuetNotificationCenter
    participant Brief as GenerateBrief
    participant LLM as LlmGateway
    Power-->>App: charging = true
    App->>Dock: show dock (run)
    Dock->>Cal: upcoming(now, now + lookahead)
    Cal-->>Dock: events (or a typed error)
    Duet-->>Dock: pending requests
    Dock->>Brief: facts (time, events, requests, battery)
    Brief->>LLM: one stateless request
    LLM-->>Brief: short text
    Brief-->>Dock: brief
    loop while the dock is showing
        Dock->>Cal: refresh every calendar.refreshMinutes
        Dock->>Brief: rewrite every brief.refreshMinutes, or on PTT
    end
    Power-->>App: charging = false
    App->>Dock: close (stops every loop)
```

Nothing refreshes while the dock is not on screen, including when the screen
turns off with the dock open.

## Set up a calendar

The R1 has no Google account, so the dock reads your calendar over the
network instead of from Android's calendar storage. Two kinds of source work:

| Source | Use it when | What to enter |
|--------|-------------|---------------|
| **iCal link** (`ics`) | Your calendar service offers a private or secret iCal / `.ics` / `webcal://` address. Most hosted and self-hosted services do. | The link. Username and password only if the link needs them. |
| **CalDAV** (`caldav`) | Your server speaks CalDAV (for example Nextcloud, Radicale, Baïkal and many hosted providers). | The URL of the calendar collection itself, plus a username and an app password. |

1. On the R1, open **⚙ Settings › Debug screen › Calendar**.
2. Pick the source type and fill in the fields. Typing long URLs on the R1 is
   fiddly; tap the field and send the text from a computer without leaving it
   in your shell history:

   ```sh
   read -rs URL && adb shell input text "$URL"; unset URL
   ```

3. Press **Save**. The dock reads it the next time it refreshes.

Notes:

- Only `https://` and `webcal://` links are accepted.
- Use an app-specific password where your provider offers one, so you can
  revoke the R1 without changing your main password.
- A CalDAV URL must point at one calendar (it usually ends in the calendar's
  name and a `/`), not at the server root. Server discovery is not supported
  yet, and CalDAV requests do not follow redirects: if the dock says the URL
  redirects, enter the final URL (often the same one with a trailing `/`).
- **Remove calendar from this device** forgets the account and turns the
  calendar off.

## Privacy

- The calendar URL, username and password are sealed with their own Android
  Keystore key and stored only on the device, excluded from backups. Treat a
  private iCal link like a password: anyone who has it can read the calendar.
- The brief sends Claude the local time, your upcoming events (titles, times
  and places), the titles of waiting Duet requests and the battery level. Set
  `brief.shareEventDetails` or `brief.shareDuetDetails` to `false` to send
  only times and counts, or turn the brief off with `brief.enabled`.
- Briefs are not saved to conversation history.

## Not yet verified on hardware

- Whether the GSI lets the launcher change window brightness and keep the
  screen on while docked.
- Whether the battery broadcast reports charging on the R1's charger.
- Readability of the layout at arm's length on the 2.88" screen.
