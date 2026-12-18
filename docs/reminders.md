# Location reminders

"When I get to the office, remind me to call Sam." Location reminders (F11)
fire when you arrive at or leave a place you saved. They use the phone's own
location providers (no Google), and your places never leave the device. The
design is in [ADR-0017](adr/0017-location-reminders.md).

## Setting up

1. Open **⚙ Settings › Places and reminders**.
2. Tap **Allow location** and allow location **while using the app**, and
   notifications. Background location is never needed.
3. Make sure location is on (**Settings › Location**).

## Saying it

Hold PTT on the reminders screen and speak:

| You say | What happens |
|---------|--------------|
| "Remember this place as the gym" | Saves where you are now as *gym*. Saying it again somewhere else moves it. |
| "When I get to the gym, remind me to stretch" | Reminds you on arrival at *gym*. |
| "When I leave the office, remind me to buy milk" | Reminds you when you leave *office*. |
| "When I leave here, remind me to take my keys" | Reminds you when you leave where you are now, without saving a place. |
| "Cancel my reminders for the gym" / "Cancel all location reminders" | Removes them. |
| "Forget the gym" | Deletes the place and its reminders. |

A place has to be saved before you can set a reminder for it by name: go
there once and say "remember this place as …". Each reminder fires once.

The screen lists your places and their reminders; tap **Delete** or
**Forget** to remove one, or **Clear all** to delete everything along with
its encryption key. The wheel scrolls and a wheel press clears the last
result.

## How it behaves

```mermaid
flowchart TD
    A[Reminder waiting] --> B[Watcher runs as a foreground service]
    B --> C{Nearest place}
    C -- far away --> D[Rare, low-power fixes]
    C -- within 1 km --> E[Frequent satellite fixes]
    D --> F{Crossed a circle?}
    E --> F
    F -- no --> C
    F -- yes --> G[Notification and spoken reminder]
    G --> H[Reminder removed]
    H --> I{Any left?}
    I -- yes --> C
    I -- no --> J[Watcher stops]
```

- While a reminder waits, a quiet "Location reminders on" notification
  shows. It goes away when none are left.
- Arriving counts once you are inside the circle (150 m by default);
  leaving counts once you are 50 m beyond it, so standing at the edge
  doesn't trigger it repeatedly.
- The first position after you set a reminder never fires it. Set "when I
  get to X" before you get there.
- On low battery (20% by default, or the power policy's saver tier, unless
  charging) the watcher checks less often. Below 10% it stops checking
  until you charge (see [Battery](#battery)).
- Once the R1 has stayed put for about five minutes, the watcher stops
  asking for positions until the motion sensor notices you moving.
- If the launcher is closed by the system, watching resumes the next time
  you go to the home screen.

Tuning lives in `config/reminders.json`; see
[configuration.md](configuration.md#location-reminders).

## Battery

The R1 usually has no network location, so each position check uses GPS.
To keep that cheap ([ADR-0019](adr/0019-power-policy-and-still-pause.md)):

- The watcher pauses while the R1 stays put and resumes on the
  significant-motion sensor. Tune or turn this off with `pauseWhenStill`,
  `stillAfterMs` and `stillRadiusMeters` in `config/reminders.json`.
- In the power policy's critical tier (10% by default), it stops checking
  until the battery recovers; see [configuration.md](configuration.md#power).
- If you don't use location reminders, set `"enabled": false` in
  `config/reminders.json`.

## Privacy

- Places, reminders and the last known inside/outside state are encrypted
  with a Keystore key on the device and are not in backups.
- Claude gets your words and the **names** of your places, never
  coordinates. Places are saved from your position, not looked up from an
  address, so no map service learns them.
- Nothing about your places is ever written to the repo or to logs.
