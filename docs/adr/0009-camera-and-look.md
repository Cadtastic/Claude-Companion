# ADR-0009: Camera adapter and the Look feature

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

Look (F2) points the R1's camera at something and asks Claude about it. Four
things needed deciding:

1. **The camera moves.** The R1's 8 MP camera sits on a motorised mount. On
   stock rabbitOS it turns to face out when needed and points down when idle.
   Community notes for Android builds drive it through a sysfs node
   (`/sys/devices/platform/step_motor_ms35774/orientation`, `180` up, `90`
   down) with root. A normal app cannot write sysfs on the hardened, unrooted
   GSI (ADR-0006), and a module that has turned may report an orientation that
   does not match where it points.
2. **When the camera is open.** Opening a camera takes hundreds of
   milliseconds, but a HOME app must not hold the camera (or show a privacy
   indicator) behind other screens.
3. **Image size.** A full 8 MP frame is slow to upload on cellular and costs
   more tokens than Claude uses: the API downscales anything past its
   long-edge limit (1568 px standard, 2576 px high-resolution tier).
4. **Keeping the feature module clean.** Features depend on `:domain` only
   (ADR-0003), yet Look needs a live viewfinder, which is CameraX UI.

## Decision

- **CameraX adapter in `:hardware`** (`CameraXCameraPort`). It owns its own
  `LifecycleOwner`, so the domain decides when the camera is open through
  `CameraPort.prepare()` and `release()`, not an activity. It binds a preview
  and a still-capture use case, and exposes the preview's `SurfaceRequest` as
  a flow.
- **Upright, right-sized images.** Each capture is rotated in pixels by the
  sensor rotation plus a configurable `extraRotationDegrees`, downscaled to
  `maxLongEdgePx` (default 1568) and encoded as JPEG before it leaves the
  adapter. Rotation is baked into the pixels, not EXIF, so Claude always sees
  the image the right way up.
- **Camera selection is configurable** (`auto`, `back`, `front`); `auto`
  takes whatever camera the GSI's HAL exposes, since the R1 has one camera on
  a rotating mount.
- **Optional motor port.** `CameraMotor` raises the camera when Look opens and
  stows it when Look closes. The sysfs adapter writes the configured node and
  quietly reports `false` when it cannot; it never runs `su`. On a hardened
  device the camera stays where it is and the user aims the R1 instead.
- **Camera lifetime tied to visibility.** The Look screen calls `start()` on
  lifecycle start and `stop()` on stop or dispose. Buttons, camera and motor
  are live only in between.
- **Capture on PTT down, ask on PTT up.** The frame matches the moment of the
  press, and the release sends it with the selected question. When
  speech-to-text lands, the transcript replaces the preset question with no
  change to the capture path.
- **`:feature-look` has no camera or DI dependency.** The viewfinder is a
  composable slot that `:app` fills with CameraX's `CameraXViewfinder`, and
  `LookViewModel` uses plain constructor injection; `:app` builds it from the
  Hilt graph through an entry point.
- **`DescribeImage` use case** in `:domain` puts the image before the
  question (Claude's recommended order) and delegates to `AskClaude`, so
  history, modes and error handling stay in one place.

```mermaid
flowchart LR
    feat[":feature-look<br/>LookScreen, LookViewModel"] --> dom[":domain<br/>CameraPort, CameraMotor,<br/>DescribeImage"]
    hw[":hardware<br/>CameraXCameraPort,<br/>SysfsCameraMotor"] --> dom
    app[":app<br/>LookRoute, viewfinder,<br/>DI wiring"] --> feat
    app --> hw
```

## Consequences

- Look logic (button handling, errors, cancellation) is unit-tested on the
  JVM with fakes; only the thin CameraX code needs a device.
- Forkers fix a sideways or upside-down picture with one config value, and
  can enable motor control on a rooted build without code changes.
- On an unrooted R1 the camera may be left pointing down after leaving
  rabbitOS; the user has to aim the device. Whether the GSI leaves the mount
  up or down is unverified until the first device test.
- The viewfinder needs the preview surface. A capture without a visible
  viewfinder is not supported today.
- `CameraPort` gains two default methods; existing fakes and adapters keep
  working.
- `AskClaude` keeps each photo in the conversation history (only outgoing
  history drops images). That is in memory today; when history is persisted
  (Room, M3) Look photos must be stored as a placeholder or expire, so photos
  do not pile up on disk.

## Alternatives considered

- **Bind to the activity lifecycle:** simpler, but the camera would stay open
  on every screen of a HOME app, or the feature would have to juggle binding
  per screen.
- **Run `su` to drive the motor:** works on rooted builds only and conflicts
  with the hardening baseline (ADR-0006).
- **Send full-resolution JPEGs with EXIF rotation:** slower uploads, more
  tokens, and relies on every consumer honouring EXIF.
- **`@HiltViewModel` in the feature module:** adds Hilt and KSP to every
  feature module for one class.
