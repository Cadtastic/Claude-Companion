# ADR-0003: Kotlin, Compose and Clean Architecture modules

- **Status:** Accepted
- **Date:** 2026-12-17

## Context

The launcher must be testable without hardware, easy to port to other devices
and easy for forkers to extend. Hardware behaviour on the GSI is uncertain.

## Decision

- Kotlin 2.x, Jetpack Compose, Coroutines/Flow, Hilt, Room, DataStore, CameraX.
- Gradle modules `:domain`, `:data`, `:hardware`, `:feature-*`, `:app`, with
  dependencies pointing inward to `:domain`.
- `:domain` is pure Kotlin and owns all port interfaces. Adapters implement
  ports; features depend only on ports and use cases.
- Version catalog (`gradle/libs.versions.toml`) for all dependency versions.

## Consequences

- Domain logic and ViewModels are unit-testable on the JVM with fakes.
- R1 specifics live in one module, so porting means replacing adapters.
- More modules and boilerplate than a single-module app; acceptable for the
  extension goals.

## Alternatives considered

- **Single module app:** faster to start, harder to test and fork.
- **Flutter / React Native:** extra runtime on a slow chip and weaker access to
  key events and notification listeners.
