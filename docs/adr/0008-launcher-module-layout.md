# ADR-0008: Launcher module layout and build tooling

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

ADR-0003 set the module shape (`:domain`, `:data`, `:hardware`, `:feature-*`,
`:app`). Scaffolding the launcher (milestone M2) raised three questions it did
not answer:

1. `:data` mixes logic that needs Android (DataStore, Keystore, assets) with
   logic that does not (the Claude API client, config parsing and layer
   merging). Android library modules need an emulator or Robolectric to test.
2. Gesture detection (long press, double press) is the same on every device,
   but the ARD placed key handling in `:hardware`.
3. Which build and style tools CI enforces.

## Decision

- Split `:data` in two:
  - `:data` is a pure Kotlin/JVM module: `AnthropicLlmGateway`, settings layer
    parsing and merging (`LayeredSettingsRepository`), in-memory history.
  - `:data-android` is an Android library with the thin platform adapters:
    asset config source, DataStore overrides, Keystore-backed `SecretStore`.
- Put device-independent hardware logic in `:domain`: `toHardwareEvents`
  (gestures), `GestureHardwareInput` (merges button sources) and
  `SimulatedButtonSource` (on-screen and test input). `:hardware` keeps only
  what needs Android: mapping `KeyEvent`s through the key map, and device
  adapters such as the camera.
- Fakes for every domain port live in the `:domain` `testFixtures` source set,
  so any module's tests can use them.
- Tooling: Gradle version catalog, Android Gradle Plugin 9 with built-in
  Kotlin, Hilt with KSP, ktlint (IntelliJ IDEA style) on every module, Android
  lint, JUnit 5 for JVM tests, and a GitHub Actions workflow running
  `./gradlew build` on every pull request.
- The Claude API client uses the official Anthropic Java SDK's beta Messages
  endpoint, so modes can opt into server-side refusal fallback.

## Consequences

- Most logic (gestures, settings, Claude streaming and error mapping, use
  cases) is tested on the JVM in seconds, without a device.
- Porting to another device means a new key map and new `:hardware`
  adapters; gesture behaviour comes for free.
- One more module than ADR-0003 listed. The ARD module table reflects it.
- Model, effort and fallback choices stay in `config/modes.json`; the client
  has no model IDs in code.

## Alternatives considered

- **One Android `:data` module with Robolectric tests:** slower tests and a
  heavier test stack for logic that never touches Android.
- **Gesture logic in `:hardware`:** every new device adapter would have to
  re-implement it, and it could only be tested on Android.
- **detekt as well as ktlint:** its Kotlin 2.5 support was still in alpha
  when this was written; revisit once a stable release supports it.
