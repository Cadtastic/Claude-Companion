# ADR-0027: Plate-reader camera alerts from OpenStreetMap, cached on the device

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

Automatic licence plate readers (ALPRs, for example Flock Safety cameras)
log every passing car. Volunteers, notably the DeFlock project, map them in
OpenStreetMap as `man_made=surveillance` + `surveillance:type=ALPR`, often
with `direction` (where the camera looks), `manufacturer` and `operator`.
F13 turns that map into a heads-up on the R1: a short spoken warning when
you approach a reader that faces you.

Forces:

- **Privacy.** The feature exists to protect location privacy, so it must
  not leak your track to a server while doing it.
- **Offline.** Readers matter most on the road, where the R1 may be on poor
  mobile data or none (ADR-0018).
- **Battery.** Watching position costs power on a 3.45 Wh cell; the guard
  (ADR-0020) decides when the feature runs and the power policy (ADR-0019)
  how hard it works.
- **Hands-free.** Warnings are for someone walking or driving: voice first,
  short, and never needing a look at the screen.
- **No Google Play services** (ADR-0006), so no fused geofencing API.
- **Licence.** OSM data is ODbL: it must be attributed.

## Decision

- **Source: OpenStreetMap through an Overpass API server.** One query per
  area: every node, way or relation tagged `man_made=surveillance` and
  `surveillance:type=ALPR` in a bounding box (`out center tags`). The
  endpoint is `overpassUrl` in `config/alpr.json`, HTTPS only, so a fork can
  point at a mirror or its own server. Redirects are never followed, bodies
  are capped at 8 MB, and the answer is treated as untrusted input:
  elements with impossible coordinates are dropped, text is length-limited
  and cleaned before it is spoken. DeFlock publishes no documented bulk API,
  so the launcher reads OSM directly rather than scraping its site.
- **The server never sees where you are, only roughly.** The download is a
  circle (`areaRadiusMeters`, 25 km) around a **grid point**: your position
  snapped to an `areaGridMeters` (5 km) grid. Everyone in the same cell
  sends the same query. A new area is fetched only when you come within
  `edgeMarginMeters` of the cached area's edge or it is older than
  `refreshAfterMs` (7 days). The settings are validated so the snapped
  circle always covers you with the margin to spare.
- **Offline cache, sealed.** The last area is kept in `noBackupFilesDir`,
  sealed with AES-GCM under its own Keystore key (`companion_alpr`) like the
  guard's home (ADR-0020): the cameras are public, but the area's centre
  says roughly where you have been. It is a cache: anything unreadable is
  deleted and downloaded again.
- **Data use follows the data saver (ADR-0018).** A missing area is fetched
  whenever online, because it is small and without it there are no
  warnings. A stale area waits until the data saver is off (Wi-Fi), unless
  `refreshWhenSavingData`. Any download attempt, good or bad, waits
  `retryAfterMs` (30 minutes) before the next: the public Overpass servers
  are shared and free.
- **Warnings: near, facing you, and ahead.** `AlprApproach` is pure and
  runs on every fix. A camera is announced once when it is within
  `alertDistanceMeters` (400 m), one of its mapped directions is within
  `facingToleranceDegrees` (60°) of the line from the camera to you, and it
  lies within `aheadToleranceDegrees` (60°) of your direction of travel.
  - "Facing you" needs only your position, not your heading, so it works
    on foot and at the first fix.
  - Direction of travel comes from two fixes at least
    `minHeadingMoveMeters` (20 m) and both fixes' errors apart, so GPS
    drift never invents one, and is forgotten after `headingStaleMs`
    (you stopped). With no heading, every camera counts as ahead: a
    warning is never lost for want of a heading.
  - A camera with no mapped direction is announced (without "facing you")
    unless `alertWhenDirectionUnknown` is off.
  - A camera that fails a test is not remembered, so turning towards it
    later still warns. An announced camera is forgotten once you are 1.5 ×
    the alert distance away, so the next pass warns again.
  - Several due at once make one warning for the nearest, with a count.
  - `manufacturers` optionally limits warnings to some makers.
- **Voice first.** The warning is spoken through the shared
  `TextToSpeech` (silent while face down, F4) and shown as one reused,
  self-expiring notification that carries "Map data © OpenStreetMap
  contributors". Distances are rounded to be easy to hear, in `units`
  (imperial by default, since most mapped readers are in the US).
- **Battery: fix pacing like location reminders (ADR-0017).**
  `AlprFixPolicy` asks for a fix every half of the time it would take to
  reach the nearest warning circle at `travelSpeedKmh`, snapped to a short
  ladder between `minIntervalMs` (3 s) and `maxIntervalMs` (2 min).
  Satellite fixes only within 2 km of a circle, balanced fixes otherwise.
  Never low-power fixes: they are often too rough to warn on, and a rough
  fix would never lead to a better request. A fix too rough for warnings
  (over `maxFixAccuracyMeters`) still triggers a download (anything within
  half the edge margin will do) and still paces the next request, as if the
  nearest camera were as close as the fix's error allows. The saver tier multiplies the interval by
  `saverIntervalFactor`; the critical tier pauses the whole guard.
- **Runs as a guarded feature.** `AlprWatcher` implements `GuardedFeature`
  with id `alpr` and joins the guard's set from its own Hilt module
  (`AlprModule`), so `GuardRuntime` starts it only while the guard is
  active and `guard.json` `features.alpr` is not `false`, inside
  `GuardService`'s location foreground service. `alpr.json` `enabled: false`
  stops it too.

```mermaid
flowchart LR
    G["GuardRuntime<br/>(ADR-0020)"] -- "active and features.alpr" --> W["AlprWatcher"]
    L["LocationSource"] -- fixes --> W
    P["PowerPolicy tier"] --> W
    W -- "need area?" --> AP["AlprAreaPolicy<br/>grid point, stale, edge"]
    AP -- "online, data saver allows" --> O["Overpass API<br/>(OSM, ODbL)"]
    O -- "cameras in circle" --> C[("Sealed cache<br/>companion_alpr")]
    C --> W
    W --> A["AlprApproach<br/>near, facing, ahead"]
    A -- "warning" --> S["Speech + notification"]
    W --> F["AlprFixPolicy<br/>next fix request"]
    F --> L
```

```mermaid
sequenceDiagram
    participant Loc as LocationSource
    participant W as AlprWatcher
    participant Map as Overpass
    participant Cache as AlprCache
    participant TTS as TextToSpeech
    W->>Cache: load()
    Loc->>W: fix
    alt no area, or near its edge, or stale and data saver off
        W->>Map: cameras within 25 km of grid point
        Map-->>W: cameras
        W->>Cache: save(area)
    end
    W->>W: AlprApproach.step(fix)
    opt camera near, facing you, ahead
        W->>TTS: "Plate reader ahead, 1000 feet, facing you."
    end
    W->>Loc: next request (AlprFixPolicy)
```

## Consequences

- Warnings work with no signal once an area is cached, and the map server
  learns at most a 5 km cell, once a week or when you leave the area.
- Coverage is only as good as community mapping, and `direction` is often
  missing; those cameras are announced without "facing you". Mapping a
  missing reader is what Report a camera (F15, ADR-0021) is for.
- Close to a camera the launcher asks for a fix every 3 seconds, which
  costs battery while driving through dense areas. The guard's auto mode,
  the saver factor and the critical pause bound it; real numbers need a
  device test.
- Heading from fixes lags a turn by one fix interval. A compass would help
  on foot but needs calibration and is noisy in a car; left as a follow-up.
- The public Overpass servers can be busy (429/504). Failures back off for
  `retryAfterMs` and the old area stays in use.
- The download box is clamped at ±180° longitude, so cameras just across
  the antimeridian are missed. Negligible for mapped readers today.
- The cache key is separate, so forgetting home or clearing history leaves
  it. It holds only public cameras and a coarse centre.
- Unverified on the R1: fix rate and accuracy from the GSI's providers at
  driving speed, TTS latency, battery cost per hour of driving.

## Alternatives considered

- **Query a small box around every fix.** Simplest and always fresh, but
  sends your exact track to the server and fails offline. Rejected.
- **Bundle a national extract in the APK.** Fully private, but large,
  out of date on day one and US-only. A fork can still point `overpassUrl`
  at its own server.
- **DeFlock's website data.** No documented API; scraping it is brittle and
  unfriendly. OSM is the source of truth DeFlock itself feeds.
- **The F11 geofence engine directly.** Its places are personal, sealed,
  presence-tracked circles with enter/exit triggers; plate readers need
  bearing tests and a rolling set of thousands of public points. The
  approach logic is new; the fix pacing idea, the location port, the
  sealed blob store and the location foreground service are reused.
- **Android's compass for heading.** Unreliable in a car and needs
  calibration; fix-to-fix bearing is good enough at the speeds that matter.
- **Bluetooth sniffing for Flock devices** (research idea 9). Low yield on a
  phone (most hits in those projects come from Wi-Fi probe requests, which
  Android can't see). Not built.
