# Duet approval pager (F5)

Duet asks before it does anything important. On the R1 those requests arrive
as web notifications from Duet's web client in IronFox (ADR-0007). The pager
shows them as cards you work through with the wheel and PTT, without opening
the browser for every request.

> **Status:** implemented, not yet verified on a real R1. Whether Duet's web
> client sends web push through IronFox and UnifiedPush is still an M1 device
> test. Everything below is designed to degrade gracefully if it does not.

## Set up

1. Install IronFox and a UnifiedPush distributor, sign in to Duet at
   `claude.ai/duet` and allow notifications for `claude.ai`
   ([flashing.md](flashing.md), [security.md](security.md)).
2. Open the launcher's debug screen and tap **Duet pager**.
3. Grant notification access. Press PTT (or tap **Allow access**) to open the
   system setting and switch on **Companion Duet pager**.

On Android 13 and later, notification access is a *restricted setting* for
side-loaded apps, so the switch may be greyed out. Either:

- open **Settings → Apps → Companion → ⋮ → Allow restricted settings**, then
  try again, or
- grant it over adb (use your own package name if you changed
  `companion.applicationId`):

  ```sh
  adb shell cmd notification allow_listener \
    dev.companion.launcher/dev.companion.hardware.duet.DuetNotificationListener
  ```

## Controls

| Input | On the pager |
|-------|--------------|
| Wheel up / down | Focus the newer / older card |
| Wheel press | Cycle the card's choices: **Open**, then each button Duet attached (for example **Approve**, **Deny**) |
| PTT | Trigger the highlighted choice |
| Double PTT | Open Duet in the browser |
| Hold PTT | Dismiss the focused card |
| Touch | Tap a choice to trigger it; **Back** returns to the debug screen |

A single PTT press fires after the double-press window
(`keymap.json` → `doublePressWindowMs`, 350 ms by default), so a double press
never also triggers the card.

```mermaid
stateDiagram-v2
    [*] --> NoAccess: access not granted
    [*] --> Connecting: access granted, listener not bound yet
    NoAccess --> Connecting: user grants access
    Connecting --> Empty: listener connected
    Empty --> Cards: Duet notification posted
    Cards --> Empty: last card removed or dismissed
    NoAccess --> NoAccess: PTT opens access settings
    Empty --> Empty: PTT opens Duet
    Cards --> Cards: wheel moves focus, PTT fires choice
```

## How it works

```mermaid
sequenceDiagram
    participant BR as IronFox
    participant NL as DuetNotificationListener
    participant NC as AndroidDuetNotificationCenter
    participant F as DuetNotificationFilter
    participant P as DuetPager
    actor User
    BR->>NL: web notification (sub-text = site host)
    NL->>NC: keep only the configured browser package
    NC->>F: package, origin, ongoing, summary checks
    F-->>P: DuetInbox (cards, newest first)
    P-->>User: cards on screen
    User->>P: wheel, PTT
    P->>NC: perform(key, Open or Action)
    NC->>F: re-check the live notification
    NC->>BR: send the notification's own PendingIntent
```

| Piece | Module | Role |
|-------|--------|------|
| `DuetNotificationFilter`, `DuetPagerState`, `DuetPager`, `toPttClicks` | `:domain` | All decisions, unit tested on the JVM. |
| `DuetNotificationListener`, `AndroidDuetNotificationCenter`, `AndroidDuetBridge` | `:hardware` | Android notification listener, intents, settings screens. |
| `DuetPagerScreen`, `DuetPagerViewModel` | `:feature-duet` | Compose cards on the 2.88" screen. |

### Which notifications count as Duet

A notification becomes a card only if all of these hold:

- it was posted by `duetBrowserPackage`;
- it is a normal alert, not an ongoing notification (downloads, media, open
  private tabs) or a group summary;
- its **sub-text** is `duetNotificationOrigin` or a subdomain of it.

Firefox-based browsers, IronFox included, put the host of the page that posted
a web notification in the sub-text, and a page cannot change it. The title and
body are never used for matching, because any site with notification
permission can write "claude.ai" there. Before an intent fires, the live
notification is checked again, so a stale card cannot trigger anything else.

The listener drops notifications from every other app as soon as they arrive.
Nothing is stored or logged.

### Triggering

The pager fires only the `PendingIntent`s the browser attached to the
notification, exactly like tapping it in the shade. It never automates the
browser or Duet's UI. Buttons that need typed input (inline reply) are left
out. On Android 14 and later the launcher opts in to let that intent bring the
browser to the front, because the launcher is the visible app when you press
PTT.

## Graceful degradation

| Situation | What you see | What PTT does |
|-----------|--------------|---------------|
| Notification access not granted | "Notification access needed" | Opens the access setting |
| Access granted, listener not bound | "Connecting to notifications…" (the pager asks the system to rebind on resume) | Opens Duet |
| Duet sends no web push | "No Duet requests" | Opens Duet |
| Card without a content intent | Card shows **Open Duet** | Opens Duet |
| Notification removed or intent cancelled | "That request is gone" | Nothing |
| Browser not installed | "Browser not installed" | Nothing; check `duetBrowserPackage` |
| Browser does not report the origin | No cards | Set `duetNotificationOrigin` to `*` (see below) |

## Configuration

Set in `config/integrations.json`, see
[configuration.md](configuration.md#integrations).

| Key | Default | Notes |
|-----|---------|-------|
| `duetBrowserPackage` | `org.ironfoxoss.ironfox` | Browser that opens Duet and posts its notifications. |
| `duetUrl` | `https://claude.ai/duet` | Opened by double PTT and every "open Duet" fallback. |
| `duetNotificationOrigin` | `claude.ai` | Host, or a URL such as `https://claude.ai`. `*` accepts every alert from the browser; only use it with a browser that does not report the origin, because then any site's notification becomes a card. |

## Testing on a device

Until Duet itself sends something, any site's web notification shows the
pipeline works: temporarily set `duetNotificationOrigin` in
`config/integrations.json` to that site's host (or `*`) and reinstall. Record what real Duet notifications
contain (title, body, buttons) in the M1 findings.
