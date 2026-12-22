# Development

How to build, test and run the launcher. For repo rules see
[contributing.md](contributing.md); for the architecture see the
[ARD](ard.md) and [ADR-0008](adr/0008-launcher-module-layout.md).

## Requirements

- JDK 17 or newer (CI uses 21).
- Android SDK with platform 37.1 (Android Studio installs it, or set
  `ANDROID_HOME`). The Gradle wrapper downloads everything else.

## Common tasks

| Task | Command |
|------|---------|
| Everything CI runs (build, ktlint, Android lint, tests) | `./gradlew build` |
| Fast JVM tests only | `./gradlew :domain:test :data:test` |
| History database and migration tests (Robolectric) | `./gradlew :data-android:testDebugUnitTest` |
| Fix formatting | `./gradlew ktlintFormat` |
| Debug APK | `./gradlew :app:assembleDebug` |
| Install on a connected R1 or emulator | `./gradlew :app:installDebug` |
| Different package name for your fork | `./gradlew :app:assembleDebug -Pcompanion.applicationId=org.example.companion` |

## Module map

```mermaid
flowchart LR
    app[":app"] --> dataAndroid[":data-android"]
    app --> hardware[":hardware"]
    app --> look[":feature-look"]
    look --> domain
    app --> data[":data"]
    app --> featureDuet[":feature-duet"]
    featureDuet --> domain
    app --> featureDock[":feature-dock"]
    featureDock --> domain
    app --> capture[":feature-capture"]
    capture --> domain
    app --> devpager[":feature-devpager"]
    devpager --> domain
    app --> camerareport[":feature-camerareport"]
    camerareport --> domain
    dataAndroid --> data
    data --> domain[":domain"]
    hardware --> domain
```

| Module | Type | What lives there |
|--------|------|------------------|
| `:domain` | Kotlin/JVM | Entities, ports, `AskClaude`, `WalkieTalkie`, `VoiceCapture`, `DevPager` and `AskAboutCheck`, sentence chunking for speech, button gesture and posture detection, `MotionGestures`, fakes in `testFixtures`. |
| `:data` | Kotlin/JVM | Claude API gateway (official Java SDK), settings layers, encrypted history logic and retention, speech model download and install, capture organizer, webhook sink and encrypted capture list, iCal and CalDAV calendar readers, GitHub code host for the dev pager. |
| `:data-android` | Android library | Asset config source, DataStore overrides, Keystore secret store, capture destinations, calendar account and code host token, Room 3 history database, capture list file (Robolectric tests). |
| `:hardware` | Android library | Key event mapping, CameraX camera adapter and camera motor, microphone capture, Vosk speech-to-text, Android text-to-speech, accelerometer, Do Not Disturb and battery saver, charger monitor, Duet notification listener and browser intents (Duet and links), email capture sink. |
| `:feature-duet` | Android library | Duet approval pager screen and ViewModel (F5). |
| `:feature-look` | Android library | Look (F2) screen and ViewModel. |
| `:feature-capture` | Android library | Voice capture (F9) screen, setup page and ViewModels. |
| `:feature-dock` | Android library | Desk dock (F6) screen and ViewModel ([dock.md](dock.md)). |
| `:feature-devpager` | Android library | Dev pager (F8) screen and ViewModel ([dev-pager.md](dev-pager.md)). |
| `:feature-camerareport` | Android library | Report a camera (F15) screen and ViewModel ([camera-report.md](camera-report.md)). |
| `:app` | Android app | HOME activity, Hilt wiring, optional first-run key setup, walkie-talkie screen with the mode dial, settings screen, debug screen, navigation. |

Features arrive as `:feature-*` modules that depend on `:domain` only.
`:app` builds their ViewModels from the Hilt graph and passes in any
platform UI they need, such as the camera viewfinder (ADR-0010).

## First run

1. Install the debug APK and press Home; choose **Companion** as the default
   launcher.
2. Enter your API key, or tap **Continue without a key** to use the launcher
   without Talk, Look and the other features that ask Claude
   ([ADR-0030](adr/0030-optional-api-key.md)); you can add one later under
   **⚙ Settings › Claude API key**. Typing on the R1 is fiddly, so you can tap the field
   and send it from a computer. Read it into a variable first so it doesn't
   land in your shell history:

   ```sh
   read -rs KEY && adb shell input text "$KEY"; unset KEY
   ```

   The key is encrypted with the Android Keystore and never leaves the device.
3. The walkie-talkie screen opens. Allow microphone access when asked. The
   speech model (about 40 MB) downloads in the background the first time;
   the status line shows progress. With a key, hold PTT (or the on-screen **Hold to
   talk** pad), speak, and release. Answers are read aloud once a
   text-to-speech engine is installed (see
   [configuration.md](configuration.md#speech)). Double-press PTT or tap
   **Duet** for the Duet pager ([duet-pager.md](duet-pager.md)).
4. The wheel (volume keys on an emulator) turns the mode dial; tap the mode
   name for the same thing by touch. Tap **⚙** for settings: pick a mode,
   clear conversation history, or open the debug screen (Back returns). The
   debug screen shows:
   - **Last key:** the name and number of any button you press, for filling
     in `config/keymap.json`.
   - **Events:** the normalised events (`PttDown`, `PttLongPress`,
     `DoublePtt`, `WheelUp`, ...) from physical buttons or the on-screen
     simulator.
   - **Gestures:** whether the accelerometer is on, the live posture
     (`resting`, `face_down`, `moving`) and whether face-down quiet is in
     effect. **Allow Do Not Disturb** opens the system screen that lets
     face-down silence notifications. Pick-ups appear under **Events** as
     `PickedUp`. Tune thresholds in `config/gestures.json`.
   - **Claude → Ping:** a short streamed round trip that checks the key.

On an emulator, the volume keys stand in for the wheel and the on-screen pad
stands in for PTT.

## App icon

The launcher ships an adaptive icon ("Wheel spark": a coral spark inside an
open cream ring, like the R1 scroll wheel, on dark clay) with a monochrome
layer for Android's themed icons. It is all vector, so there are no
per-density PNGs.

| Piece | File |
|-------|------|
| Background, wheel and spark colours | `app/src/main/res/values/ic_launcher_colors.xml` |
| Foreground (wheel and spark) | `app/src/main/res/drawable/ic_launcher_foreground.xml` |
| Themed-icon layer | `app/src/main/res/drawable/ic_launcher_monochrome.xml` |
| Adaptive icon wiring | `app/src/main/res/mipmap-anydpi/ic_launcher.xml`, `ic_launcher_round.xml` (identical; change both together) |
| Editable source | [assets/app-icon.svg](assets/app-icon.svg) |

To recolour it for your fork, change the three colours. To use your own icon,
replace both drawables with 108dp vectors that keep their artwork inside the
centre 66dp circle (the safe zone every launcher mask shows).

<img src="assets/app-icon.svg" alt="Companion app icon" width="96">
