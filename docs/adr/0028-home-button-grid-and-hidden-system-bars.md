# ADR-0028: A home button grid that folds away, and hidden system bars

- **Status:** Accepted
- **Date:** 2026-12-21

## Context

The walkie-talkie screen is the launcher's home. Its shortcuts (Look, Note,
Duet, Dev, Settings) sat in one row of text buttons above the answer. With the
launcher's own text size (up to 200%, see
[configuration.md](../configuration.md#display)) that row no longer fits the
R1's 2.88" screen, and the last buttons, Settings among them, fall off the
edge. Android's navigation bar (Back, Home, Recents) also stays on screen the
whole time and takes height the small display cannot spare.

## Decision

- With nothing to read, the home screen shows its buttons as a grid
  (`homeButtons`, `homeColumns` in `config/display.json`). Tiles grow with the
  text size and the grid scrolls when they no longer fit, so no button is ever
  pushed off the screen.
- While an exchange, an answer, an error, a tool question or a waiting-answers
  notice is up, the buttons fold into a ☰ menu next to the mode name. The
  decision is a pure function in `:domain` (`HomeLayout`).
- **Clear screen** in the menu, or Back, clears the last exchange from the
  screen (`WalkieTalkie.dismiss`) and brings the grid back. History is kept.
  An exchange in progress or a tool confirmation cannot be cleared.
- Settings must always be one of the home buttons; config without it is
  rejected, so a fork cannot lock itself out.
- The launcher hides Android's navigation bar with `WindowInsetsController`
  and transient-by-swipe behaviour: a swipe in from the bottom edge shows it
  for a moment. The status bar stays unless configured
  (`systemBars` in `config/display.json`).

## Consequences

- Every button stays reachable at every text size, and the answer gets the
  whole screen while it is up.
- Reaching a feature while an answer is showing takes one extra tap (☰).
- Back and Home need a swipe when the navigation bar is hidden. Each screen
  already has its own Back handling, and the R1's PTT and wheel need no bar.
- The bars are hidden only inside the launcher; other apps, IronFox included,
  keep Android's own behaviour.

## Alternatives considered

- **Shrink the row's text or make it scroll sideways:** defeats the text size
  setting, and a sideways scroll hides buttons with no sign they exist.
- **Always show the ☰ menu:** every feature costs two taps even on an empty
  screen.
- **Hide the bars for the whole system (`adb` immersive policy or a
  navigation overlay):** reaches outside the launcher and differs between
  Android versions; a forker could not turn it off in config.
