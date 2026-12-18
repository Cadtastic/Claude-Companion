# ADR-0001: Run an Android GSI instead of rabbitOS

- **Status:** Accepted; Google apps part superseded by [ADR-0006](0006-hardened-degoogled-os.md)
- **Date:** 2026-12-17

## Context

The goal is the real Claude Duet experience plus custom hardware features.
rabbitOS 3 accepts an Anthropic API key and offers a Creations SDK with PTT,
wheel and accelerometer events, but it gives Claude inside Rabbit's agent, not
Duet. Rabbit officially supports bootloader unlocking (developer mode) and
provides a flash tool to return to stock. Community reports show an Android 14
GSI (LineageOS 21 with Google apps) running on the R1 with mic, camera and SIM
working.

## Decision

Unlock the bootloader and flash a LineageOS 21 `arm64` GSI with Google apps.
Treat the R1 as a small Android device.

## Consequences

- The official Claude app, and therefore Duet, can be installed from Play.
- We write a normal Android app and get the full Android API surface.
- Warranty is void (the R1 is discontinued, so this matters little); flashing
  wipes the device; stock is recoverable with Rabbit's flash tool.
- Hardware mappings (PTT, wheel) are unverified and must be discovered per
  device, so they are configuration, not constants.
- GSI quirks (launcher crashes, missing widget service, camera) must be
  documented and worked around.

## Alternatives considered

- **Stay on rabbitOS 3 with a Claude key:** no flashing, but no Duet and less
  control over the device.
- **Creation (web app) talking to our own backend:** limited to a WebView and
  Rabbit's runtime; no Duet.
