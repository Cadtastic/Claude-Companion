# ADR-0018: Mobile data, a data saver and an offline queue

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

F7 asks the launcher to work away from Wi-Fi: on a SIM's mobile data, and
gracefully with no connection at all. The R1 has a nano-SIM slot with
data-only 4G LTE (no calls or SMS, no 5G, no eSIM), and a GSI picks up the
modem through its own Android framework, so the launcher sees mobile data
like any phone would. Four things needed deciding:

1. How the launcher learns about the network, without Google libraries
   (ADR-0006) and without polling.
2. What "use less data" means for a device whose traffic is mostly short
   streamed text. Speech is recognised on the device (ADR-0009), so audio
   never leaves it; the large items are Look photos (F2) and the one-off
   speech model download (tens of megabytes).
3. What happens to a question, photo or voice capture made with no
   connection. ADR-0013 promised that capture retries would come with F7.
4. How to keep queued questions and photos private, given that history
   (ADR-0011) and captures (ADR-0013) are encrypted and short-lived.

## Decision

- **Connectivity port.** `ConnectivityMonitor` in `:domain` exposes a
  `StateFlow<Connectivity>`: transport, internet, validated, metered,
  roaming and Android's own Data Saver switch. `AndroidConnectivityMonitor`
  in `:hardware` uses `ConnectivityManager.registerDefaultNetworkCallback`
  and the `ACTION_RESTRICT_BACKGROUND_CHANGED` broadcast; it needs only the
  install-time `ACCESS_NETWORK_STATE` permission.
- **One policy, pure and tested.** `NetworkPolicy` answers every question the
  same way everywhere: online means internet plus a passed connectivity check
  (`network.requireValidated`, on by default, so a captive portal counts as
  offline); the data saver is on when `network.dataSaver` is `always`, or
  `auto` on a metered or roaming network or with Android's Data Saver on.
- **Data saver as a settings decorator.** `DataSaverSettingsRepository` wraps
  the layered settings and, while saving, caps the photo size and JPEG
  quality (`network.saver`, 1024 px and 75 by default instead of 1568 px and
  85) and can swap the default mode (`network.saver.modeId`, empty by
  default). Features keep reading `SettingsRepository` and never learn about
  the network, so Look's camera shrinks photos on mobile data without Look
  changing (Open/Closed). Modes picked on the dial are left alone: text costs
  a few kilobytes, and overriding the user's pick would surprise them.
- **Speech model waits for Wi-Fi.** `DownloadingSpeechModelRepository` asks a
  `downloadAllowed` gate before downloading; while the saver is on (or the
  device is offline) the state is `WaitingForWifi`, and the walkie-talkie
  starts the download by itself once an unmetered network appears.
  `network.saver.downloadSpeechModel` allows mobile data.
- **Offline queue.** `Outbox` (port) holds `OutboxEntry`s of two kinds:
  - `Question`: a walkie-talkie question or a Look photo plus question, with
    its conversation and mode;
  - `CaptureRetry`: a voice capture still owed to the webhook, or still to be
    organised because Claude could not be reached.

  `OfflineQueue` is the front door: screens ask `isOnline()` before sending
  and `offer…()` work that could not go. It enforces `outbox.maxItems` and
  `outbox.maxPhotos` by refusing new work, never by dropping older work, and
  returns false so the screen can say the work was not kept.
  `OutboxDrainer` runs for the life of the process, started by the
  `Application`. Once online it sends entries oldest first, one at a time,
  so answers arrive in the order the questions were asked. It backs off
  exponentially after a failure, but tries at once when the network changes.
  Lost connections and API key problems never count towards
  `outbox.maxAttempts` (the user can fix them); entries past
  `outbox.maxAgeHours` are dropped unsent, so a stale question is never
  asked; expired entries are purged hourly even while offline. A failing
  question holds up the questions behind it (to keep their order), but a
  failing capture retry only holds up itself. Storage errors never stop the
  drainer: it backs off and tries again.
- **When something is queued.** A question is queued straight away when the
  device is offline (no waiting for a timeout), or when its request fails
  with a network error before any answer text arrived. A partial answer is
  never re-asked. Voice capture keeps ADR-0013's no-loss rules: offline, the
  words are saved as one note at once; the queue later organises them,
  replaces the note in the local list (same id, and only if the user hasn't
  deleted it), and sends the result to the webhook. Email is never retried:
  it needs the user to press Send. Organising later is only queued for a
  capture kept in the local list or still owed to a webhook. If the queue is
  a capture's only copy and the entry is dropped or finishes undelivered,
  the capture moves to the local list instead of being lost.
- **Queued answers.** Answers go through `AskClaude`, so the exchange lands
  in history like any other, and are offered to the walkie-talkie screen,
  which shows them (without speaking) when it is empty or already showing
  queued answers, or when the user taps "Show new answers". It never replaces
  an answer the user is reading.
- **Storage.** `EncryptedOutbox` mirrors the capture list: one AES-GCM blob
  under its own Keystore alias (`companion_outbox`), written with `AtomicFile`
  in no-backup storage, deleted when the queue empties. Queued photos are
  kept (a Look question means nothing without its photo) and leave with
  their entry. **⚙ Settings › Clear history** empties the queue first (so a
  drain in progress, which re-reads each entry before sending it, sends
  nothing more), destroys its key, and forgets answers not shown yet.

```mermaid
flowchart LR
    talk["Walkie-talkie / Look / Voice capture"] -->|isOnline?| queue[OfflineQueue]
    queue -->|offer| outbox[("EncryptedOutbox<br/>AES-GCM, own key")]
    monitor[ConnectivityMonitor] --> drainer[OutboxDrainer]
    outbox --> drainer
    drainer -->|questions| ask[AskClaude]
    drainer -->|captures| organize[CaptureOrganizer] --> webhook[Webhook sink]
    ask --> history[(History)]
    drainer -->|answers| talkScreen[Talk screen]
```

## Consequences

- A forker on mobile data gets smaller uploads and no surprise model download
  without configuring anything; everything is tunable in
  `config/network.json`.
- The queue only drains while the launcher process runs. As the HOME app it
  rarely stops; if it does, entries wait on disk until it starts again.
  A background job (WorkManager) would need Google-free scheduling and is
  left for later.
- Answers to queued questions are held in memory until shown. If the process
  dies first, the exchange is still in history, but the talk screen won't
  offer it.
- Queued photos are personal data at rest. They are encrypted, capped at five
  by default and expire after 48 hours, but `outbox.queueLook: false` keeps
  them off the device entirely.
- `EncryptedOutbox` repeats a little of `EncryptedCaptureInbox`'s sealed-blob
  logic. A shared sealed-list store can replace both later.
- The connectivity check behind `validated` talks to the OS's configured
  captive-portal URL. If a hardened OS disables that check and networks never
  validate, set `requireValidated` to false.

## Alternatives considered

- **Polling with a request to the API.** Wastes data and battery; the
  platform already knows the network state.
- **Per-feature data saver checks.** Every feature would need the monitor
  and the rules; the settings decorator keeps features unaware.
- **Lower `maxTokens` or a cheaper model by force on mobile data.** Saves
  money, not data: a whole answer is a few kilobytes. Offered as an opt-in
  saver mode instead.
- **WorkManager for the queue.** Survives process death, but adds a
  dependency and scheduling semantics for little gain on a launcher that is
  always running.
- **Room for the queue.** A new schema and migrations for a list that is
  normally empty; the sealed blob is simpler and already proven for captures.
- **Dropping the oldest entry when full.** Silently loses something the user
  said; refusing the new one lets the screen say so while the user is
  looking.
