# ADR-0022: Photo privacy guard with on-device detection and sensitive places

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

Look (F2, ADR-0010) sends a photo of whatever the camera sees to Claude.
Photos often include bystanders' faces and other people's number plates,
which the user may not mean to share. The same photo may also sit in the
offline queue (ADR-0018) or in history (ADR-0011). Some places, such as a
clinic, a client's office or a child's school, call for no camera at all.

Constraints that shape the design:

1. **No Google services** (ADR-0006). ML Kit and MediaPipe are Google
   libraries; the guard must run with neither.
2. **Fail closed.** A photo the guard could not check must not leave.
3. **Every camera consumer is covered**, including features added later
   (for example reporting a camera, F15).
4. **No battery cost while idle.** Background location is already the
   launcher's largest standby cost (ADR-0019).
5. **Public-domain repo** (ADR-0005): no third-party model files in git.

## Decision

- **Guard at the port.** The composition root binds `CameraPort` to
  `GuardedCameraPort` and `SpeechToText` to `GuardedSpeechToText`, both
  decorators in `:domain/privacy`. Look and every later feature get the
  guarded port without knowing it exists.
- **Redact before anything else sees the photo.** `PhotoRedactor` decodes
  the photo (`ImageCodec`), asks `SensitiveRegionDetector` for faces and
  plates, covers each box grown by `marginPercent`, and re-encodes a JPEG
  with no metadata. What Claude gets, what the queue stores and what
  history saves are all the redacted photo. With nothing found, the original
  bytes pass unchanged (the camera adapter already writes no EXIF).
- **Solid boxes by default.** `FILL` leaves nothing of the region.
  `PIXELATE` is offered for faces only: coarse mosaics of a few characters
  can be guessed back, so plates are always filled.
- **Detectors: YuNet and LPD-YuNet from the OpenCV model zoo**, run with
  ONNX Runtime (`com.microsoft.onnxruntime:onnxruntime-android`, MIT, Maven
  Central) on the CPU. YuNet (MIT, 0.2 MB) takes a 640×640 letterboxed
  photo; photos over 1000 px are also searched in four overlapping quarters,
  so background faces are not shrunk below what YuNet can see. LPD-YuNet (Apache 2.0, 4 MB) takes 320×240, so plates are also
  searched in four overlapping quarters (`plateTiles`). Letterboxing,
  output decoding and non-maximum suppression are plain Kotlin in `:data`,
  checked against the zoo's Python reference on sample images. Only the
  runtime itself (`TensorSessionFactory`) is in `:hardware`.
- **Models downloaded on first use, pinned by SHA-256**, like the speech
  model (ADR-0009). `DetectorModelFiles` names each file after its hash,
  rejects a download that does not match and re-hashes a file once per
  process before loading it. The default URLs name a fixed model zoo commit,
  not a branch, so an upstream change cannot break every device at once.
  URLs and hashes are config, so a fork can point at better models.
- **Fail closed.** If the models are missing, still downloading or fail to
  load, or inference throws, `capture()` throws
  `CameraFailure.PRIVACY_GUARD_NOT_READY` and the photo is dropped. Opening
  Look starts the download, so it is usually done before the first press.
- **Sensitive places reuse F11 places.** The user saves a place by voice on
  the reminders screen and marks it sensitive under **Settings › Privacy
  guard**. `SensitivePlaceMarks` stores only the place IDs. Inside a marked
  place, the senses in `blockInSensitivePlaces` (camera by default,
  optionally the microphone) refuse to start: the camera is not opened and
  the motor stows it again.
- **Location on demand only.** `SensitivePlaceCheck` asks for one fix when
  a guarded sense is about to be used and at least one place is marked, and
  reuses a fix for `maxFixAgeMs` (30 s), counting it 2 m less certain per
  second of age. There is no watcher. A fix counts as inside when its
  uncertainty circle reaches the place at all. Look opens the camera, and
  so the check, before it raises the motor. An unknown
  location (no permission, no fix, poor accuracy) follows
  `whenLocationUnknown`: `allow` by default, `block` for the cautious.

```mermaid
flowchart TD
    Press["PTT down in Look"] --> Check{"Inside a marked place?"}
    Check -->|yes| Blocked["CameraFailure.BLOCKED_HERE<br/>camera stays closed"]
    Check -->|no or unknown and allowed| Capture["CameraXCameraPort.capture()"]
    Capture --> Ready{"Models ready?"}
    Ready -->|no| Closed["CameraFailure.PRIVACY_GUARD_NOT_READY<br/>photo dropped"]
    Ready -->|yes| Detect["YuNet faces + LPD-YuNet plates<br/>on the device"]
    Detect --> Found{"Anything found?"}
    Found -->|no| Send["Original photo"]
    Found -->|yes| Redact["Cover boxes, re-encode JPEG"]
    Redact --> Send2["Redacted photo"]
    Send --> Out["Claude, offline queue, history"]
    Send2 --> Out
```

## Consequences

- Bystanders' faces and plates no longer reach Claude in the common case,
  at the cost of up to five face runs and five plate runs per photo. On a
  desktop CPU a face run takes tens of milliseconds; the R1 is to be measured.
- The APK grows by ONNX Runtime's native library (about 15 MB per ABI).
- Claude cannot read a plate or describe a face the user meant to ask
  about. Switch `redact` or `redactPhotos` off for that.
- Detection misses things: small or turned faces, and plates unlike the
  Chinese plates LPD-YuNet was trained on. The guard lowers exposure; it is
  not a guarantee. US plates in particular are unverified.
- The first photo needs a network to fetch about 4 MB of models. Until then
  Look refuses to send photos, by design.
- Screens and documents are not detected; no permissively licensed model
  that fits was found.
- The guard spends no battery while idle. A marked place costs one location
  fix when the camera opens, at most once per `maxFixAgeMs`.

## Alternatives considered

- **ML Kit face detection (bundled model).** Works without Play services
  but is a closed Google library, against ADR-0006.
- **OpenCV for Android.** Its `FaceDetectorYN` runs the same model, but the
  AAR is larger and we would still decode LPD-YuNet ourselves.
- **Android's `FaceDetector` (API 1).** No download, but finds only
  frontal eye pairs and no plates; too weak to rely on.
- **Bundling the models in the APK.** Simplest offline story, but puts
  third-party model files into a public-domain repo.
- **A geofence watcher for sensitive places.** Would block the camera
  before Look opens, but costs battery all day for a rare event.
- **Blur instead of fill.** Gaussian blur is the most reversible of the
  three; rejected as a default.
