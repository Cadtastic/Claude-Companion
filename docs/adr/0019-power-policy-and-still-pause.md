# ADR-0019: A shared power policy, and pausing location while still

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

The R1 has a 3.45 Wh battery. Stock rabbitOS drains about 2% an hour in
standby with a SIM, and about 0.7% an hour on Wi-Fi only, according to owner
reports ([battery.md](../battery.md)). Radios and the screen dominate, and
the OS settings in battery.md address them. Two launcher problems remain:

1. **Each feature judges the battery on its own.** Gestures pause in the
   system battery saver (ADR-0012), location reminders stretch their
   interval below `lowBatteryPercent` (ADR-0017), and dock mode reads the
   charger. There is no single answer to "how hard should we save power
   now?", so a new feature would add a fourth rule.
2. **Location reminders likely run on GPS alone.** The de-Googled GSI
   (ADR-0006) has no network location provider, so `fused` falls back to
   GPS for every fix, whatever `FixQuality` asks for. While the R1 sits on a
   desk, the watcher keeps taking fixes that tell it nothing new. This is
   the launcher's largest standby cost (ADR-0017).

## Decision

- **`PowerPolicy` in `:domain/power`.** It combines `PowerMonitor`,
  `BatterySaver` and `config/power.json` into a `PowerTier`:
  `NORMAL`, `SAVER` or `CRITICAL`. Charging is always `NORMAL`; otherwise
  the level picks the tier (`saverBelowPercent` 30, `criticalBelowPercent`
  10), and the system battery saver lifts `NORMAL` to `SAVER` when
  `followSystemSaver` is on. The rules are a pure function (`tierFor`), the
  same shape as `NetworkPolicy` (ADR-0018).
- **Features read the tier.**
  - Motion gestures get `PowerPolicy.asBatterySaver()`, so they pause in
    any tier but `NORMAL`. `MotionGestures` itself is unchanged.
  - `LocationPolicy` treats any tier but `NORMAL` like low battery: a
    longer interval and no satellite-only fixes.
  - In `CRITICAL`, location reminders stop asking for fixes until the tier
    recovers (`pauseRemindersWhenCritical`). The foreground service stays
    up with no location request, so watching resumes without the launcher
    being reopened.
- **Still pause for location reminders.** A new `MotionTrigger` port
  (`awaitMotion()`) wraps Android's significant-motion sensor in
  `:hardware` (`AndroidSignificantMotion`). It is a one-shot wake-up
  sensor that runs in the sensor hub. `StillnessDetector` in `:domain`
  watches trusted fixes. Once they stay within `stillRadiusMeters` plus
  their accuracy for `stillAfterMs` (100 m and 5 minutes by default),
  `GeofenceMonitor` drops its location request and waits on the trigger.
  When the device moves, it forgets the anchor and asks for a fix again.
  A newly watched place also ends the pause until one fix has set its
  inside/outside state, so a "when I leave" set while sitting still still
  fires later. A critical pause forgets stillness, since motion during it
  goes unseen. Without the sensor, or with `pauseWhenStill` off, nothing
  changes.

```mermaid
stateDiagram-v2
    [*] --> Watching
    Watching --> StillPause: fixes stay put for stillAfterMs
    StillPause --> Watching: significant motion
    Watching --> CriticalPause: tier is CRITICAL
    StillPause --> CriticalPause: tier is CRITICAL
    CriticalPause --> Watching: tier recovers
    Watching --> [*]: no reminder left
```

## Consequences

- One place decides power behaviour, and forkers tune it in
  `config/power.json`. New features should read `PowerPolicy.tier`, not
  the battery.
- On a desk, the watcher takes a few fixes and then none until the R1
  moves. A stationary R1 inside a place with a "when I leave" reminder
  still fires when it is carried out, because moving re-arms fixes.
- Gestures now also pause below 30% battery, not only in the system saver.
  Set `saverBelowPercent` and `criticalBelowPercent` to 0 and
  `followSystemSaver` to false to keep them on.
- Unverified on the R1: whether the GSI exposes the significant-motion
  sensor, whether it wakes the device with the screen off, and how quickly
  the first fix after motion arrives. The trigger holds no wake lock of
  ours, so the device could sleep again before the location request is
  made; if that shows up on the device, hold a short partial wake lock in
  the adapter. If `requestTriggerSensor` fails, the adapter returns at
  once, so the watcher keeps working without the pause.
- Tiers have no hysteresis: a battery level flickering at 30% or 10% can
  switch tiers back and forth. Add a small margin if that shows up.
- `ReminderSettings.lowBatteryPercent` stays for compatibility. It overlaps
  with the `SAVER` tier; a later change can fold it into `power.json`.

## Alternatives considered

- **Accelerometer polling for stillness.** Accurate, but it keeps the CPU
  waking with the screen off; significant motion is designed for this.
- **Platform proximity alerts or hardware geofencing.**
  `LocationManager.addProximityAlert` polls GPS itself and gives no control
  over intervals, and the GNSS geofence HAL is not exposed to apps.
- **A network location provider.** It would need microG or a third-party
  backend, which ADR-0006 rules out.
- **Per-feature battery checks.** The current state; it doesn't scale and
  makes behaviour hard to predict.
