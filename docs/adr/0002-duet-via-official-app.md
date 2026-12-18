# ADR-0002: Use Duet through the official Claude app

- **Status:** Superseded by [ADR-0007](0007-duet-via-web.md)
- **Date:** 2026-12-17

## Context

Claude Duet runs on Anthropic's cloud with the Claude apps as clients. It has
no public API. Automating another app's UI is brittle and may break terms of
service.

## Decision

The launcher never drives the Claude app. It integrates only through public
Android mechanisms: launching the app with an intent, and (with the user's
permission) reading its notifications and firing their own actions.

## Consequences

- Duet works exactly as Anthropic ships it, with no maintenance burden on us.
- The Duet approval pager (F5) is limited to what Duet's notifications contain.
- If Anthropic publishes a Duet API, a new ADR can add a direct adapter behind
  the existing `DuetBridge` port.

## Alternatives considered

- **Accessibility-service UI automation:** brittle, high-privilege, likely
  against terms.
- **Re-implementing Duet on the Claude API:** large effort and not the real
  product; kept only as a fallback ("Duet-lite") if the app is unusable on the
  small screen.
