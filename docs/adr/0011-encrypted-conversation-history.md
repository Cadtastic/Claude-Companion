# ADR-0011: Encrypted, short-lived conversation history

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

F1 needs conversation history that survives a launcher restart (PRD FR-5),
behind the existing `ConversationRepository` port. The R1 is a low-trust
device ([security.md](../security.md)): the bootloader stays unlocked, there
is no secure element, and anyone with USB access and time can read its flash.
History is the most personal data the launcher holds, so how it is stored
matters more than on a phone.

Questions to settle:

1. Which persistence library and version.
2. Whether, and how, to encrypt history at rest.
3. How much to keep, and who decides.
4. How schema changes are kept safe.

## Decision

- **Room 3** (`androidx.room3`, KSP only, coroutine-first, `SQLiteDriver`
  based) in `:data-android`, using the platform SQLite through
  `AndroidSQLiteDriver`. Room 2 is in maintenance mode, and Room 3 keeps the
  same entity, DAO and migration model.
- **Logic stays on the JVM.** `:data` holds a small `HistoryStore` interface,
  the `EncryptedConversationRepository` (retention, encryption, caching) and
  `SwitchableConversationRepository`. `:data-android` only adds the Room store
  and the Keystore key. This follows ADR-0008: the parts that can go wrong are
  tested in seconds without a device.
- **Per-message AES-256-GCM** with a non-exportable Android Keystore key
  (alias `companion_history`, separate from the API key). Each row stores
  `conversation_id`, `created_at` and an opaque `payload`; role, text and
  images are all inside the ciphertext. The conversation ID and timestamp are
  bound in as associated data, so a payload copied to another row will not
  open. Clearing history deletes the rows **and destroys the key**, so copies
  left in freed pages or the journal become unreadable.
- **Minimal retention, configurable** in `config/history.json` and on-device
  settings ([configuration.md](../configuration.md#history)): 7 days, 100
  messages per conversation, no images. `persist: false` keeps history in
  memory only and wipes what was saved. Retention runs at start-up, on every
  change of these settings, hourly while the launcher runs, and on every
  append; expired rows are hidden from reads even before they are deleted.
- **Saving is best effort.** If the Keystore key is unavailable, the message
  is not saved and the conversation carries on. Unreadable rows are skipped,
  never shown, and age out.
- **Schemas are exported and committed** to `data-android/schemas/`.
  Each version bump needs a `Migration` in `HistoryMigrations`.
  `HistoryDatabaseMigrationTest` (Robolectric) checks that the committed
  schema matches the code and that every older version migrates, and CI
  fails if a build changes the committed schema. Only a downgrade
  (side-loading an older build) may drop history.

```mermaid
flowchart LR
    ask["AskClaude"] --> sw["SwitchableConversationRepository"]
    sw -- "persist: false" --> mem["InMemoryConversationRepository"]
    sw -- "persist: true" --> enc["EncryptedConversationRepository"]
    enc --> cipher["AesGcmHistoryCipher"]
    cipher --> ks[("Android Keystore key")]
    enc --> store["RoomHistoryStore"]
    store --> db[("history.db<br/>id, conversation_id, created_at, payload")]
    settings["history settings"] --> sw
    settings --> enc
```

```mermaid
sequenceDiagram
    participant Ask as AskClaude
    participant Repo as EncryptedConversationRepository
    participant Cipher as AesGcmHistoryCipher
    participant Store as RoomHistoryStore
    Ask->>Repo: append(conversationId, message)
    Repo->>Cipher: seal(JSON message, AAD = conversationId + time)
    Cipher-->>Repo: version + IV + ciphertext
    Repo->>Store: insert(conversationId, time, payload)
    Repo->>Store: trim to maxMessagesPerConversation
    Repo->>Store: delete rows older than retentionDays
    Repo-->>Ask: Conversation (decrypted, cached by row ID)
```

## Consequences

- A copied `history.db` or a backup is useless without the device's Keystore.
  The app already opts out of backups and device transfer.
- This does not stop someone who can run code on an unlocked, booted R1: the
  Keystore will decrypt for the app. Short retention is the main defence
  there, which is why the defaults are small.
- Conversation IDs and message times are visible in the database file. They
  are needed to apply retention without the key. Timestamps more than a day
  in the future (a wrong clock) are treated as expired.
- History never breaks a conversation: Keystore or database failures are
  reported (without content) and the message is simply not saved.
- `AskClaude` saves a turn and its answer in two calls; if `persist` flips
  between them, they can land in different stores. Harmless, and accepted.
- Each read decrypts through the Keystore. An in-memory cache of 256 opened
  messages keeps observing a conversation cheap.
- Room 3 and Robolectric come from Google Maven, so `:data-android` builds
  and tests in CI only for sessions that cannot reach it (as before).
- A settings screen with **Clear history** (FR-5) can call
  `ConversationRepository.clearAll()`.

## Alternatives considered

- **SQLCipher for the whole database:** encrypts metadata too, but adds a
  native library and a passphrase to manage, and plugs into Room through
  SupportSQLite, which Room 3 keeps only as a compatibility wrapper. Field encryption with a Keystore key gives the
  same protection for message content with no extra native code.
- **No encryption, rely on file-based encryption:** Android FBE protects data
  only before the first unlock after boot. A stolen R1 that was used since its
  last reboot would expose everything.
- **`setUnlockedDeviceRequired` on the key:** would block reads while the
  screen is locked, but key errors while locked would drop messages and
  complicate the dock and pager features. Revisit if those never write
  history while locked.
- **Keeping history in memory only:** simplest and safest, but fails FR-5.
  It remains available as `persist: false`.
- **Room 2.8:** in maintenance mode; a new project should start on Room 3.
