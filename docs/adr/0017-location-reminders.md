# ADR-0017: Location reminders with on-device geofencing

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

F11 lets the user say "when I get to the office, remind me to call Sam" and
be reminded on arrival. The usual Android answer is the Play services
Geofencing API, but the R1 runs a de-Googled GSI with no Play services or
microG (ADR-0006). Four things needed deciding:

1. Where position comes from, and how to watch geofences without draining a
   small battery.
2. How a spoken request becomes a reminder, and what Claude may see.
3. How a place gets its coordinates without telling a geocoding service
   where the user lives and works.
4. How watching keeps running with the screen off, given Android's limits
   on background location.

Places are among the most personal data the device holds, and the repo is
public, so nothing about them may live in config (ADR-0005).

## Decision

- **Platform `LocationManager` only.** `AndroidLocationSource` (`:hardware`)
  uses the AOSP fused provider when present (Android 12+), else GPS, else a
  network provider if the user installed one. The domain sees a
  `LocationSource` port with `status()`, `fixes(FixRequest)` and
  `currentFix(timeoutMs)`.
- **Our own geofence logic, in `:domain`.** `GeofenceEvaluator` is pure:
  - fixes worse than `maxFixAccuracyMeters` are ignored, and each decision
    counts the fix's own error: inside needs the fix within the radius with
    an error no larger than the radius; outside needs the whole error circle
    beyond radius + `exitHysteresisMeters`; anything else keeps the previous
    state, so one poor fix or jitter at the edge never flips a place;
  - ARRIVE fires on outside → inside, LEAVE on inside → outside;
  - the first trusted fix only records presence, so a reminder never fires
    just because watching started. Presence is dropped for places nobody
    watches, so it can't go stale.
- **Battery-aware polling.** `LocationPolicy` picks each `FixRequest` from
  the distance to the nearest geofence edge:
  - interval = half the time to reach the edge at `travelSpeedKmh`, kept
    within `minIntervalMs`..`maxIntervalMs` and snapped to a fixed ladder so
    small moves don't re-register;
  - satellite fixes only within 1 km of an edge, low-power fixes beyond
    20 km, and a minimum update distance of a quarter of the edge distance;
  - at or below `lowBatteryPercent` and not charging, the interval is
    multiplied by `lowBatteryIntervalFactor` and satellites are not used.
  `GeofenceMonitor` re-requests only when the policy's answer changes.
- **Claude reads the request, names only.** `ClaudeReminderInterpreter`
  (`:data`) sends the transcript and the list of saved place names with a
  fixed prompt, using the mode in `config/reminders.json`, and parses one
  JSON command: `remind`, `save_place`, `forget_place`, `cancel` or
  `unclear`. Coordinates are never sent. Requests never enter conversation
  history. `HandleReminderCommand` acts on the command.
- **Places come from a fix, never an address.** "Remember this place as the
  gym" saves the current position. "When I leave here…" makes a transient
  place at the current position, already marked inside, with its radius
  widened to twice the fix's error, and removed with its last reminder. No
  geocoder is used.
- **Encrypted on device.** Places, reminders and presence are one AES-GCM
  blob (`EncryptedLocationReminderStore`, Keystore alias
  `companion_reminders`) written with `AtomicFile` in no-backup storage.
  **Clear all** deletes the blob and the key. `config/reminders.json` holds
  only tuning.
- **A foreground service, never background location.** The launcher starts
  `LocationReminderService` (type `location`) while it is visible and a
  reminder is waiting. A location foreground service started from the
  foreground keeps "while in use" access with the screen off, so
  `ACCESS_BACKGROUND_LOCATION` is never requested. The service stops when
  nothing is left to watch or location goes away, and is not sticky.
- **At least once.** A firing reminder is announced (notification, plus
  speech unless the device is face down) before it is removed, so a crash in
  between can repeat it but never lose it. Reminders fire once.

## Consequences

- Works on any GSI with a GPS or fused provider and no Google code.
- Detection is only as fast as the current interval: near a place it is
  within about `minIntervalMs`; far away the first fix after setting off can
  take up to `maxIntervalMs`. Fast travel straight into a small radius can be
  noticed a little late.
- Presence is kept while the watcher is down (location off, process killed).
  The first fix afterwards is judged against it, so a crossing that happened
  meanwhile fires late; a visit that both arrived and left while the watcher
  was down is missed.
- A persistent low-priority notification shows while reminders wait; Android
  requires it for the foreground service.
- If Android kills the launcher process, watching resumes the next time the
  launcher is shown, because a background start of a location service is not
  allowed. When one provider is switched off the adapter moves to another;
  when location comes back, the visible launcher restarts the watcher.
- GPS indoors can be slow or absent; saving a place prefers the fused
  provider and times out after `fixTimeoutMs`.
- Unverified on the R1: which providers the GSI exposes, fix accuracy and
  time to first fix, and battery drain over a day.

## Alternatives considered

- **Play services or microG geofencing.** Rejected by ADR-0006.
- **`LocationManager.addProximityAlert`.** Platform API, but the platform
  polls with no battery policy of ours, has no hysteresis, and fires through
  PendingIntents that are hard to test. Our evaluator is simple and fully
  unit-tested.
- **Geocoding addresses (Android `Geocoder`, Nominatim).** `Geocoder` has no
  backend on a de-Googled GSI, and an online geocoder would learn the user's
  places. Saving from a fix needs no service.
- **Sending coordinates to Claude** to resolve "near the station" requests.
  Not needed for the feature and a needless privacy cost.
- **`WorkManager` or alarms instead of a service.** Background work can't
  hold location access without the background permission, and periodic work
  is too coarse (15 minutes minimum) near a place.
