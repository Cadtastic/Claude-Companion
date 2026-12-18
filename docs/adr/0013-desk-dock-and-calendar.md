# ADR-0013: Desk dock mode and a Google-free calendar

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

F6 asks for a glanceable screen while the R1 charges: the time, the next
calendar event, pending Duet items and a short brief written by Claude. Three
things needed deciding.

1. **Where events come from.** The R1 runs a de-Googled GSI with no Google
   account or sync adapter (ADR-0006), so the Android calendar provider is
   usually empty. Most calendar services, including self-hosted ones, publish
   either a private iCalendar (`.ics`) link or a CalDAV endpoint.
2. **What the brief may send to Claude.** Calendar titles and Duet requests
   can be personal. The brief is useful only with some of that context.
3. **When the dock appears.** A launcher cannot bring itself to the front from
   the background on Android 14, and taking over the screen mid-conversation
   would be rude.

## Decision

- **Calendar sources:** `none` (default), `ics` or `caldav`, chosen in
  `config/dock.json` or on the device. The URL and any username and password
  are entered on the device and sealed with their own non-exportable Keystore
  key, like the API key. Private iCal links contain access tokens, so the URL
  is treated as a secret too. Only `https://` (and `webcal://`, rewritten to
  `https://`) is accepted, and HTTPS-to-HTTP redirects are refused. CalDAV
  REPORTs never follow redirects (HTTP clients would replay them as GET).
- **Parsing:** [biweekly](https://github.com/mangstadt/biweekly) (BSD-2-Clause)
  parses iCalendar and expands recurrences (RRULE, RDATE, EXDATE,
  RECURRENCE-ID) in `:data`. CalDAV uses one `calendar-query` REPORT with a
  time range and server-side `expand`. Responses that contain a DTD are
  rejected before parsing (no XXE or entity expansion), then parsed with a
  namespace-aware DOM parser. Bodies are capped at 5 MiB.
- **Brief:** a `GenerateBrief` use case sends one stateless request with the
  configured mode's model and effort, the brief prompt and a small token cap.
  It bypasses `AskClaude`, so briefs never enter conversation history. Event
  titles and Duet titles are sent only while `shareEventDetails` and
  `shareDuetDetails` are on; otherwise only times and counts are sent.
  Untrusted text is collapsed to single, length-capped, quoted fields, and the
  default prompt says never to follow instructions inside them.
- **Activation:** a `PowerMonitor` port (sticky `ACTION_BATTERY_CHANGED`
  receiver) feeds `dockTransitions`. The app enters the dock on connect only
  from an idle walkie-talkie screen, and leaves on disconnect only if charging
  opened it. A dock left open off the charger lets the screen sleep normally.
- **Lifetime:** `DockDashboard` runs its refresh loops (clock, calendar,
  brief, dimming) only while the dock is on screen and the activity is
  started, so a screen that turns off stops them. Timer briefs are skipped
  while dimmed at night and caught up on wake.

## Consequences

- Works with any service that exports iCal or CalDAV, with nothing personal
  in the repo, and no Google dependency.
- Dock refreshes cost one calendar fetch every 15 minutes and one small Claude
  request an hour by default, only while the dock is showing.
- CalDAV needs the calendar collection URL; there is no server discovery yet.
- The Android calendar provider is not read. A forker whose GSI syncs a
  calendar through another app can add a reader later behind the same port.
- On-device behaviour is unverified until the first hardware test:
  brightness control, keep-screen-on while charging and the battery
  broadcast on the GSI.

## Alternatives considered

- **Android `CalendarContract`:** needs a sync adapter and an account on the
  device, which the de-Googled baseline avoids; also a broad permission.
- **ical4j:** more complete, but larger and with known rough edges on Android
  (time zone cache, service loading). biweekly is small, Java 8 compatible and
  includes recurrence expansion.
- **Our own RRULE expander:** small for simple rules, error-prone for the
  long tail (BYSETPOS, time zones, exceptions).
- **Brief through `AskClaude`:** would mix ambient briefs into the user's
  conversation and history.
- **A foreground service that launches the dock:** background activity starts
  are restricted on Android 14 and the feature does not justify a persistent
  service.
