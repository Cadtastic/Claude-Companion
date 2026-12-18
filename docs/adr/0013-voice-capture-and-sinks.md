# ADR-0013: Voice capture, organising with Claude, and capture sinks

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

F9 lets the user hold PTT and ramble, then turns what was said into tasks and
notes and sends them somewhere useful. Three things needed deciding:

1. How Claude turns a transcript into items, given that the `LlmGateway`
   port streams text and has no structured-output option yet.
2. Where captures go first ([PRD](../prd.md) open question 2). Forkers keep
   tasks in very different places, so the launcher cannot ship integrations
   for every app, and the de-Googled OS (ADR-0006) has no mail or sync
   accounts by default.
3. How to keep destinations (webhook URLs, tokens, email addresses) out of
   the repo, since they are personal or secret (ADR-0005).

The overriding requirement is that a capture is never silently lost: the
user said it once, on a device with no keyboard, and may not remember it.

## Decision

- **Capture flow in `:domain`.** `VoiceCapture` drives listen, organise and
  deliver. Recording is a small `Dictation` helper over the existing
  `SpeechToText` port (ADR-0009). Captures never enter conversation history.
- **Organising.** `CaptureOrganizer` is a port; `ClaudeCaptureOrganizer` in
  `:data` sends the transcript with a fixed prompt that asks for a small JSON
  document (`kind`, `title`, `details`, `due`, `tags`). The capture mode
  (`config/capture.json` → `modeId`) supplies model, effort and refusal
  fallback, and the token limit is capped by `maxTokens`. Parsing is
  forgiving (code fences, unknown fields and kinds), and due dates stay in the
  speaker's words, so Claude never invents a date.
- **No-loss rules.** Once PTT is released:
  - the transcript is saved to the local list as a draft before Claude sees
    it, so a process death while organising or sending loses nothing (later
    writes reuse the capture's id and replace the draft);
  - if organising fails or the answer can't be read, the transcript becomes
    one note;
  - unless the local list or a webhook took the capture, it stays in the
    local list. An email draft doesn't count, since it can be discarded;
  - PTT presses and leaving the screen are ignored until the capture is done,
    including while the recogniser is still producing the final words;
  - words heard before a microphone failure are kept.
- **Sinks behind one port.** `CaptureSink` has three adapters, chosen in
  `config/capture.json` → `sinks`:
  - `local`: an encrypted list on the device, shown on the capture screen.
  - `webhook`: HTTPS `POST` of a versioned JSON body to a URL, with an
    optional bearer token. This reaches n8n, Home Assistant, Zapier-style
    services, a todo app's API or the user's own proxy (F10) without the
    launcher knowing about any of them. The transcript is left out unless
    `includeTranscript` is on, and redirects are not followed.
  - `email`: opens the user's mail app with the capture pre-filled for their
    address. The user presses Send, so the launcher never holds mail
    credentials.
- **Destinations are on-device secrets.** Webhook URL, token and email
  address are entered on the capture setup page and sealed together with
  AES-256-GCM under their own Keystore key in the secrets DataStore, which is
  excluded from backups. Config only says which sinks are on.
- **Local list storage.** The list is one AES-GCM blob (its own Keystore
  alias, `AesGcmHistoryCipher`) written with `AtomicFile` in no-backup
  storage. It is small (200 captures by default), so a whole-file rewrite is
  simpler than another Room schema. A blob that can never be opened (key gone)
  is dropped; a transient Keystore error never overwrites it.

## Consequences

- Forkers can wire captures into almost any tool with a webhook and no code.
- Email depends on a mail app being installed (for example K-9 Mail or
  Thunderbird from F-Droid); without one the sink reports "no email app".
- The JSON-in-text approach can fail on a malformed answer; the fallback note
  keeps the words. If `LlmGateway` gains structured outputs, the organizer
  can switch to them without touching the domain.
- A webhook that is down loses nothing, but there is no retry queue yet. The
  offline queue (F7) should retry undelivered captures.
- `Dictation` duplicates a little of `WalkieTalkie`'s listening loop. The
  walkie-talkie can adopt it in a later refactor.

## Alternatives considered

- **Share intent to any app.** Flexible, but needs a chooser tap on a tiny
  screen every time and can't be automated. Email covers the
  "send to myself" case with a fixed target.
- **SMTP from the launcher.** Would need mail credentials on the device and
  an extra dependency; rejected.
- **App-specific integrations (Todoist, Notion, CalDAV).** Each needs its own
  auth and maintenance. A webhook reaches them through the user's automation
  tool; dedicated adapters can still be added behind `CaptureSink`.
- **Storing destinations in `config/capture.json`.** Simple, but forkers
  would commit personal addresses and secret URLs; rejected (ADR-0005).
- **Room for the local list.** Already used for history, but a second
  schema and migrations for a small list wasn't worth it.
