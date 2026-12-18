# ADR-0012: Motion gestures from the accelerometer

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

F4 asks for two gestures: lying the R1 face-down mutes speech and
notifications, and picking it up shows the home (briefing) card. Every gesture
must be possible to turn off, with no sensor polling when it is off. The R1
has an accelerometer but a small battery, and the launcher must stay free of
Google libraries (ADR-0006), which rules out activity recognition from Play
services.

Questions to settle:

1. Where posture and gesture logic lives.
2. When the sensor runs, so gestures cost little battery.
3. What "mute notifications" means on a de-Googled GSI.
4. What "mute speech" means for an answer that is already playing.

## Decision

- **Raw samples in, logic in `:domain`.** The `Accelerometer` port only
  delivers samples. `PostureDetector` (pure Kotlin) turns them into
  `FACE_DOWN`, `RESTING` and `MOVING`, plus a pick-up event, and
  `MotionGestures` applies the user's settings. This follows ADR-0008: device
  adapters stay thin and the behaviour is tested on the JVM. The old
  `MotionSensor` port, which expected the adapter to classify posture, is
  removed.
- **Detection rules.** Rest means the reading stays close to where it started
  for `settleMs`; face-down is a rest with the screen within
  `faceDownToleranceDegrees` of the table. A lift is a tilt beyond
  `pickUpTiltDegrees` or a jolt beyond `pickUpShakeMs2`. A pick-up is a lift
  after at least `pickUpMinRestMs` of rest, confirmed after
  `pickUpConfirmMs` if the device has not turned face-down or settled again,
  so flipping the R1 onto its face is not also a pick-up.
- **Battery.** The sensor is registered only while the launcher is in the
  foreground (`MainActivity` runs `MotionGestures.run()` while started), only
  while a gesture is on, and not while battery saver is on (configurable). It
  samples at 5 Hz by default, and the sensor hub may batch samples when
  `maxReportLatencyMs` is set. With the screen off, nothing listens.
- **Quiet outlives the foreground.** A device left face-down stays quiet after
  the screen turns off; quiet ends at the first reading the other way up, or
  when gestures are turned off or paused.
- **Speech.** `QuietAwareTextToSpeech` wraps the one text-to-speech engine:
  quiet stops speech in progress and skips new sentences. Answers still
  stream on screen.
- **Notifications.** If the user allows Do Not Disturb access, face-down sets
  the priority-only filter, so alarms and anything the user allows through
  still ring. The launcher never overrides a mode the user chose, only undoes
  its own change, and remembers that change on disk so a restart cannot leave
  Do Not Disturb on for good. Without access, only speech is muted.
- **Pick-up.** `MotionGestures.pickUps` emits an event; the app returns to the
  home card from any screen except Look (the camera is aimed by hand) and the
  debug screen (where gestures are tested). Until the dock and briefing card
  (F6) land, the home card is the walkie-talkie screen.

## Consequences

- Gestures do nothing while the screen is off: picking up the R1 does not wake
  it. Waking would need a wake-up sensor and a wake lock, which costs battery
  and is left for later if needed.
- Quiet, and any Do Not Disturb it set, ends only when the launcher sees the
  device the other way up. If you pick the R1 up and go straight into another
  app, it stays quiet until you return to the launcher (Home). A leftover Do
  Not Disturb change from a crash or restart is undone the next time gestures
  run with the device not face-down.
- A pick-up needs the device to keep moving or be held away from where it
  rested after the lift; a bump on the table, or flipping a face-up R1 onto
  its face, is not a pick-up.
- Thresholds are guesses until tested on the R1. They live in
  `config/gestures.json`, and the debug screen shows the live posture to help
  tune them.
- Do Not Disturb needs a one-time grant in system settings (debug screen,
  **Allow Do Not Disturb**). The `ACCESS_NOTIFICATION_POLICY` permission
  alone grants nothing.
- Features that speak go through the shared `TextToSpeech` binding, so they
  are muted without knowing about gestures.

## Alternatives considered

- **Classify posture in the Android adapter:** would need re-implementing per
  device and could only be tested on Android.
- **Platform gesture sensors** (`TYPE_PICK_UP_GESTURE`, wrist tilt): hidden or
  vendor-specific, not available to a normal app on a GSI.
- **Significant-motion sensor for pick-up while the screen is off:** cheap,
  but it fires on any walk with the device and still needs a wake lock to show
  anything. Reconsider if wake-on-pick-up is wanted.
- **Run the sensor in a foreground service:** a permanent notification and a
  constant battery cost for a gesture that only matters while the screen is on.
- **Mute with the ringer or media volume:** changes user settings the user may
  not expect, and does not stop notification vibration on every device.
