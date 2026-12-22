# ADR-0030: The Claude API key is optional

- **Status:** Accepted
- **Date:** 2026-12-22
- **Amends:** [ADR-0004](0004-direct-api-optional-proxy.md)

## Context

The launcher would not open until an Anthropic API key was entered. API use
is billed separately from a Claude plan, and Duet, reached through the
browser ([ADR-0007](0007-duet-via-web.md),
[ADR-0029](0029-duet-in-a-custom-tab.md)), never uses that key. Someone who
only wants Duet, notes and the privacy features had to pay for API access to
get past the first screen.

Duet has no documented API, so walkie-talkie questions cannot be sent to it
instead.

## Decision

- First-run setup asks once and offers **Continue without a key**. The choice
  is remembered. **⚙ Settings › Claude API key** adds, replaces or removes a
  key at any time, and the launcher adapts at once.
- **Double PTT keeps its meaning** with or without a key: it opens the Duet
  pager. Without a key, a single press on the home screen does nothing.
- What cannot work without Claude's API is hidden: hold-to-talk, the mode
  dial, Look, your tools and camera reports. Features that only use Claude for
  a part keep the rest. Saved tool servers stay listed in Settings, so their
  tokens can still be removed:

| Feature | Without a key |
|---------|---------------|
| Voice notes | Saved and sent as one plain note, not organised into items |
| Dev pager | Cards and checks work; asking about them is hidden |
| Desk dock | Clock, calendar and Duet cards work; no written brief |
| Room check | Scans and lists findings; no explanation |
| Location reminders | Existing ones still fire and can be deleted; new ones need a key |

- The stored choice sits next to the encrypted key. Clearing the key, as the
  duress wipe does ([ADR-0023](0023-panic-and-duress-button.md)), clears the
  choice too, so a wipe always ends on the first-run screen.
- Features depend on `ApiKeyStatus`, which says only whether there is a key.
  `SecretStore` extends it and stays the only way to the key itself.

```mermaid
stateDiagram-v2
    [*] --> Undecided
    Undecided --> Saved: key entered
    Undecided --> Skipped: Continue without a key
    Skipped --> Saved: key added in Settings
    Saved --> Skipped: key removed in Settings
    Saved --> Undecided: duress wipe, or key unreadable
    Skipped --> Undecided: duress wipe
```

## Consequences

- The launcher costs nothing to use beyond what the person already has.
- A feature that calls Claude must decide what it does without a key.
- Questions already queued offline when a key is removed stay queued until a
  key is added or they expire. They no longer hold up notes behind them.
- Notes still need the offline speech model, so it is downloaded either way.

## Alternatives considered

- **A setting in `config/`:** needs a rebuild to change, and the presence of
  a key already says it. Rejected.
- **Showing every feature with a "needs a key" message:** clutters a 2.88"
  screen with buttons that do nothing. Rejected.
- **Sending PTT questions to Duet:** there is no supported way to pass text in
  or read the answer back. Rejected.
