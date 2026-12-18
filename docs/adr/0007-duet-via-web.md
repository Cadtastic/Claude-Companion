# ADR-0007: Use Duet through its web client in a hardened browser

- **Status:** Accepted
- **Date:** 2026-12-18
- **Supersedes:** [ADR-0002](0002-duet-via-official-app.md)

## Context

[ADR-0006](0006-hardened-degoogled-os.md) removes Google apps from the R1, and
the official Claude apps are reported to refuse sign-in on unlocked devices.
Claude Duet is a separate product from the Claude app and is available on iOS,
Android, Mac and the web, with the web client at `claude.ai/duet`. Duet still
has no public API.

## Decision

- Duet runs as the web client at `claude.ai/duet` in **IronFox**, a hardened
  Firefox fork from F-Droid that supports push notifications without Google
  Play services through UnifiedPush.
- The launcher's `DuetBridge` opens Duet with an Android `VIEW` intent for the
  configured Duet URL and browser package. It never automates the browser.
- The Duet pager (F5) reads notifications posted by the configured browser
  package and keeps only those from the configured Duet origin. PTT fires the
  notification's own content intent.

## Consequences

- Duet works as Anthropic ships it on the web, without Play Integrity checks
  that an unlocked device cannot pass.
- Push needs a UnifiedPush distributor app (Sunup is reported to work) and site
  notifications must be allowed for `claude.ai`. Whether Duet's web client
  sends web push at all is unverified and is part of the M1 device test. If it
  does not, F5 falls back to "open Duet" with no alerts.
- Browser notifications carry less structure than app notifications, so F5
  cards may show only a title and a line of text.
- Browser package, Duet URL and notification filter are configuration, so
  forkers can use another browser.

## Alternatives considered

- **Official Claude or Duet Android app:** reported to fail sign-in on
  unlocked devices and needs Google Play services. Rejected for now.
- **Cromite (hardened Chromium):** strong site isolation, but Chromium web push
  on Android depends on Firebase Cloud Messaging, so no Duet alerts without
  Google. A good choice if you do not need alerts.
- **A WebView inside the launcher:** no web push, weaker isolation, and it puts
  Anthropic's login page inside our app. Rejected.
- **Re-implementing Duet on the Claude API ("Duet-lite"):** still the fallback
  if the web client is unusable on the 2.88" screen.
