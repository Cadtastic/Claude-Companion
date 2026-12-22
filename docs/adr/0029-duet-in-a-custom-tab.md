# ADR-0029: Open Duet in a Custom Tab of the hardened browser, not a WebView

- **Status:** Accepted
- **Date:** 2026-12-22
- **Amends:** [ADR-0007](0007-duet-via-web.md)

## Context

Under [ADR-0007](0007-duet-via-web.md), the Duet page and double PTT open
`claude.ai/duet` in IronFox with a plain `VIEW` intent. That switches to the
full browser, with its tabs and toolbar, which feels like leaving the
companion. The wish is for Duet to work from the launcher's own Duet page.

Embedding Duet in an Android WebView was considered again and still fails:

- WebView does not support the Push API, so Duet could never alert the
  device, and the pager (F5) would have nothing to read.
- Google sign-in refuses embedded WebViews.
- The login page would run inside the launcher, which could read its
  cookies and inject script. A WebView also has weaker isolation than a
  hardened browser.

## Decision

- By default the Duet handoff opens a **Custom Tab** in the configured
  browser (`androidx.browser`). The page is the browser's own, in a panel over
  the launcher with as little chrome as the browser allows (no title, the URL
  bar hides on scroll, no share button). It is started from the launcher's
  activity, so it joins the launcher's task instead of adding a Recents
  entry, and Back closes it.
- `duetOpenAs` in `config/integrations.json` picks `panel` (default) or
  `browser` (the full browser, as before).
- A Custom Tab is still a `VIEW` intent for the same package, so a browser
  without Custom Tabs support opens the page normally. The launcher still
  never falls back to another browser.

## Consequences

- Sign-in, cookies, web push and site isolation stay with IronFox, so the
  pager keeps working.
- Duet feels part of the companion without the launcher ever handling
  Anthropic's login page.
- The panel's toolbar belongs to the browser and cannot be removed.
- Unverified on the device: that IronFox shows Custom Tabs, as Firefox does;
  that the tab shares the signed-in session; that IronFox honours the
  hidden-title and URL-bar extras; and that repeated double PTT presses do
  not stack several tabs.

## Alternatives considered

- **WebView in the launcher:** no web push, sign-in blocked, and weaker
  isolation. Rejected again.
- **Embedding GeckoView:** keeps a Gecko engine and could carry push, but it
  adds a large engine to the app and a second browser profile to sign in to.
  Rejected.
- **Trusted Web Activity:** would hide the toolbar, but it needs Digital Asset
  Links published by claude.ai for this app. Not possible.
