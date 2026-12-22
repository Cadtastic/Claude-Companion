# Architecture Requirements Document (ARD)

| | |
|---|---|
| **System** | Claude Companion for the Rabbit R1 |
| **Status** | Draft v0.1 |
| **Last updated** | 2026-12-18 |
| **Related** | [PRD](prd.md) · [ADRs](adr/README.md) · [Configuration](configuration.md) |

## 1. Context

```mermaid
flowchart LR
    U(["User<br/>voice, camera"]) --> HW["R1 hardware<br/>PTT, wheel, camera, sensors"]
    HW -- "key events, frames" --> L["Companion launcher<br/>(this repo)"]
    L -- HTTPS --> API["Claude API"]
    L -. "HTTPS (optional)" .-> P["Your MCP servers<br/>(F10)"]
    L -. "HTTPS, on confirm" .-> OSM["OpenStreetMap notes<br/>(F15)"]
    L -. "HTTPS, coarse area" .-> OVP["Overpass API, OSM data<br/>(F13)"]
    L -- "intents,<br/>notification access" --> BR["Hardened browser<br/>Duet web client"]
    BR -- HTTPS --> AC["Anthropic cloud<br/>(Duet)"]
```

The launcher owns everything hardware-facing. Duet runs as Anthropic's web
client in a hardened browser. The two interact only through public Android
mechanisms: launch intents and notifications (ADR-0007). The OS is a vanilla,
de-Googled GSI (ADR-0006), so nothing in the launcher may depend on Google
Play services.

## 2. Architectural drivers

| Driver | Source | Architectural response |
|--------|--------|------------------------|
| Hardware-first UX | G1, NFR-2 | Hardware input normalised into domain events; UI built around a wheel focus model. |
| Forkability | G4, NFR-9 | All user values in configuration; R1 specifics isolated in `:hardware`. |
| Testability | NFR-7 | Pure-Kotlin `:domain` with ports; adapters swappable with fakes. |
| Privacy and secrets | G5, NFR-4/5 | Keystore storage; no telemetry; repo hygiene rules. |
| Uncertain platform | Risks | Ports and adapters so GSI quirks are contained in one module. |

## 3. Constraints

- **Platform:** Android 14 (API 34) GSI on a MediaTek Helio P35, 4 GB RAM,
  2.88" touchscreen. `minSdk` 33, `targetSdk` 34.
- **Language and UI:** Kotlin 2.x, Jetpack Compose (ADR-0003).
- **No Google dependencies:** no Play services, Firebase, Google speech service
  or other Google-only APIs (ADR-0006).
- **Duet:** no public API; only intents and notifications (ADR-0007).
- **License:** everything in the repo is public domain (Unlicense); dependencies
  must have permissive licenses compatible with redistribution.

## 4. Logical architecture

Clean Architecture with dependencies pointing inward (ADR-0003).

```mermaid
flowchart TB
    app[":app<br/>composition root: HOME activity, DI graph, navigation"]
    feat[":feature-*<br/>Compose screens + ViewModels"]
    data[":data<br/>JVM adapters: Claude API, settings layers"]
    dataAndroid[":data-android<br/>Android adapters: DataStore, Keystore, assets"]
    hw[":hardware<br/>adapters: keys, camera, speech, sensors, notifications"]
    dom[":domain<br/>entities, use cases, ports<br/>pure Kotlin, no Android imports"]
    app --> feat
    app --> data
    app --> dataAndroid
    dataAndroid --> data
    app --> hw
    feat --> dom
    data --> dom
    hw --> dom
```

| Module | Responsibility | May depend on |
|--------|----------------|---------------|
| `:domain` | Entities (`Conversation`, `Message`, `Mode`, `HardwareEvent`), use cases (`AskClaude`, `DescribeImage`, `DuetPager`, `MotionGestures`, `VoiceCapture`, `DockDashboard`, `GenerateBrief`, `OfflineQueue`, `OutboxDrainer`, `RunRoomCheck`, `ExplainRoomReport`), network policy and data saver, posture detection, port interfaces. | Kotlin stdlib, coroutines |
| `:data` | Pure Kotlin/JVM: `AnthropicLlmGateway`, settings layer parsing and merging, encrypted history logic and retention (ADR-0011), capture organizer and webhook sink (ADR-0013), iCal and CalDAV calendar readers (ADR-0014), encrypted offline queue (ADR-0018), mDNS and SSDP codecs and the multicast listener for the room check (ADR-0024), OpenStreetMap notes client and camera identifier (ADR-0021). | `:domain` |
| `:data-android` | Android adapters for `:data`: asset config source, DataStore overrides, Keystore `SecretStore`, capture destinations and calendar account store, Room 3 history database and Keystore history key, Wi-Fi multicast access for the room check. | `:data` |
| `:hardware` | `AndroidKeyInputSource` (KeyEvents → buttons via key map), CameraX adapter, speech in/out, accelerometer, Do Not Disturb and battery saver adapters, charger monitor, connectivity monitor, Wi-Fi scanner, notification listener. Button gestures and posture detection live in `:domain` (ADR-0008, ADR-0012). | `:domain` |
| `:feature-*` | One module per feature; Compose UI + ViewModel calling use cases: `:feature-duet` (F5), `:feature-look` (F2), `:feature-capture` (F9), `:feature-dock` (F6), `:feature-devpager` (F8), `:feature-reminders` (F11), `:feature-camerareport` (F15), `:feature-panic` (F17), `:feature-roomcheck` (F18). | `:domain` |
| `:app` | Wiring (Hilt), HOME intent filter, navigation, first-run flow. | all |

### Domain ports

```kotlin
interface LlmGateway        { fun stream(request: ChatRequest): Flow<ChatDelta> }
interface SpeechToText      { fun listen(awaitStop: suspend () -> Unit): Flow<SpeechResult>; suspend fun prepare() }
interface TextToSpeech      { suspend fun speak(text: String); fun stop() }
interface SpeechModelRepository { val state: StateFlow<SpeechModelState>; suspend fun ensureReady(): SpeechModelState }
interface CameraPort        { suspend fun capture(): ImageBytes; suspend fun prepare(); fun release() }
interface CameraMotor       { suspend fun move(position: CameraPosition): Boolean }  // optional; R1 rotating camera
interface HardwareInput     { val events: Flow<HardwareEvent> }  // PttDown, PttUp, WheelUp, WheelDown, WheelPress, DoublePtt
interface Accelerometer     { val available: Boolean; fun samples(periodMs: Long, maxLatencyMs: Long): Flow<AccelerationSample> }
interface NotificationSilencer { fun hasAccess(): Boolean; fun requestAccess(); suspend fun silence(): Boolean; suspend fun restore() }
interface BatterySaver      { val active: Flow<Boolean> }
interface MotionTrigger     { val available: Boolean; suspend fun awaitMotion() }  // significant motion, ADR-0019
interface GuardStore        { val state: Flow<GuardState>; suspend fun update(change: (GuardState) -> GuardState): GuardState }  // ADR-0020
interface WifiPresence      { val connectedSsid: Flow<String?> }  // guard home rule
interface BluetoothPresence { val connectedDevices: Flow<Set<BluetoothDeviceRef>> }  // guard home rule
interface GuardedFeature    { val id: String; suspend fun run() }  // runs while the guard is active
interface ConversationRepository { /* history and memory */ }
interface SettingsRepository     { val settings: Flow<CompanionSettings> }
interface ApiKeyStatus      { val keyState: Flow<ApiKeyState> }   // the key is optional (ADR-0030)
interface SecretStore : ApiKeyStatus { suspend fun apiKey(): String? }
interface ModeSelectionStore { val selectedModeId: Flow<String?>; suspend fun select(modeId: String) }  // mode dial (F3)
interface DuetBridge        { suspend fun open(): DuetResult }
interface DuetNotificationCenter { val inbox: Flow<DuetInbox>; suspend fun perform(key: String, target: DuetTarget): DuetResult; /* dismiss, requestAccess, refresh */ }
interface CaptureOrganizer  { suspend fun organize(transcript: String, mode: Mode, instructions: String, maxTokens: Long): OrganizeResult }
interface CaptureSink       { val type: SinkType; suspend fun deliver(capture: Capture): SinkOutcome }  // local, webhook, email
interface CaptureInbox      { val captures: Flow<List<Capture>>; suspend fun add(capture: Capture, maxCaptures: Int); /* remove, clearAll */ }
interface CaptureDestinationStore { val destinations: Flow<CaptureDestinations>; suspend fun save(d: CaptureDestinations); suspend fun clear() }
interface PowerMonitor      { val status: Flow<PowerStatus> }      // charging, battery percent (F6)
interface CalendarSource    { suspend fun upcoming(from: Instant, until: Instant): CalendarResult }
interface CalendarAccountStore { suspend fun get(): CalendarAccount?; suspend fun set(account: CalendarAccount); suspend fun clear() }
interface CodeHost          { suspend fun openPullRequests(repo: RepoRef, limit: Int, includeDrafts: Boolean): CodeHostResult<List<PullRequest>>; suspend fun failureDetails(/* repo, check, logTailLines */): CodeHostResult<FailureDetails> }  // F8
interface CodeHostTokenStore { suspend fun get(): CodeHostToken?; suspend fun set(token: CodeHostToken); suspend fun clear() }
interface LinkOpener        { suspend fun open(url: String): Boolean }
interface ConnectivityMonitor { val connectivity: StateFlow<Connectivity> }  // F7: transport, validated, metered, roaming
interface Outbox            { val entries: Flow<List<OutboxEntry>>; suspend fun add(entry: OutboxEntry); /* update, remove, clearAll */ }
interface LocationSource    { fun status(): LocationStatus; fun fixes(request: FixRequest): Flow<LocationFix>; suspend fun currentFix(timeoutMs: Long): LocationFix? }
interface LocationReminderStore { val book: Flow<ReminderBook>; suspend fun update(change: (ReminderBook) -> ReminderBook): ReminderBook; suspend fun clearAll() }
interface ReminderInterpreter { suspend fun interpret(transcript: String, placeNames: List<String>, mode: Mode, maxTokens: Long): InterpretResult }
interface ReminderAlerts    { suspend fun alert(reminder: LocationReminder, place: Place) }   // notification (F11)
interface ToolServerStore   { val servers: Flow<List<ToolServer>>; suspend fun save(servers: List<ToolServer>) }  // F10, sealed
interface ToolServerClient  { suspend fun listTools(server: ToolServer): ToolListing; suspend fun callTool(server: ToolServer, tool: McpTool, argumentsJson: String): ToolResult }
fun interface SurveillanceIdentifier { suspend fun identify(photo: ImageBytes, mode: Mode, maxTokens: Long): IdentifyResult }  // F15, photo only
interface MapNotes          { suspend fun openNotesNear(point: GeoPoint, radiusMeters: Int): MapNotesResult<List<NearbyNote>>; suspend fun create(note: MapNoteDraft): MapNotesResult<PostedNote> }  // OSM notes
fun interface ToolApprover  { suspend fun approve(approval: ToolApproval): Boolean }  // PTT allows, wheel or timeout declines
interface WifiScanner       { suspend fun scan(timeoutMs: Long): WifiScan }  // F18, ordinary scan, never joins
interface LanDiscovery      { suspend fun discover(listenMs: Long, sendQueries: Boolean, serviceTypes: Set<String>): LanScan }  // mDNS + SSDP, ADR-0024
interface PanicStore        { val setup: Flow<PanicSetup>; suspend fun saveSetup(s: PanicSetup); suspend fun activeAlert(): ActiveAlert?; /* saveActiveAlert, clearAll */ }  // F17, sealed
fun interface PanicSender   { suspend fun send(contact: PanicContact, message: PanicMessage): DeliveryOutcome }  // ntfy or JSON webhook
interface PinHasher         { fun hash(pin: String): PinHash; fun matches(pin: String, hash: PinHash): Boolean }  // PBKDF2
interface PanicFeedback     { fun countdownTick(); fun sent(); fun stopped() }  // vibration
interface ImageCodec        { suspend fun decode(image: ImageBytes): PixelImage; suspend fun encode(image: PixelImage, jpegQuality: Int): ImageBytes }  // F16
interface SensitiveRegionDetector { val state: StateFlow<GuardModelState>; suspend fun prepare(): GuardModelState; suspend fun detect(image: PixelImage, kinds: Set<RegionKind>): List<SensitiveRegion> }
interface SensitivePlaceMarks { val marked: Flow<Set<String>>; suspend fun mark(placeId: String, sensitive: Boolean); suspend fun clearAll() }
interface TensorSessionFactory { fun open(model: File): TensorSession }  // ONNX Runtime in :hardware (ADR-0022)
```

Features depend only on these interfaces (Dependency Inversion). Each adapter
has a fake in a shared test-fixtures source set.

## 5. Key runtime flows

**Walkie-talkie (F1)**

```mermaid
sequenceDiagram
    actor User
    participant In as R1InputSource
    participant VM as WalkieTalkie
    participant STT as SpeechToText (Vosk)
    participant UC as AskClaude
    participant LLM as LlmGateway
    participant TTS as TextToSpeech
    participant Repo as ConversationRepository
    User->>In: press PTT
    In->>VM: PttDown
    VM->>TTS: stop()
    VM->>STT: listen(awaitStop)
    STT-->>VM: partial transcript (shown live)
    User->>In: release PTT
    In->>VM: PttUp
    VM->>STT: stop signal
    STT-->>VM: final transcript
    VM->>UC: invoke(transcript, mode)
    UC->>LLM: stream(ChatRequest)
    loop each delta
        LLM-->>VM: ChatDelta (render)
        VM->>TTS: speak(sentence) when one is complete
    end
    UC->>Repo: save exchange
```

1. `R1InputSource` maps the configured PTT key down to `PttDown`.
2. The `WalkieTalkie` use case (driven by the talk screen's ViewModel) stops
   TTS, cancels any answer in flight and starts `SpeechToText.listen()`. Vosk
   recognises on the device (ADR-0009); partial text shows while speaking.
3. `PttUp` (or `maxListenMs`) ends capture and yields the final transcript; `AskClaude` builds a `ChatRequest` from the active
   `Mode` (model ID, system prompt) and recent history.
4. `LlmGateway.stream()` emits deltas; the UI renders them; `SentenceChunker`
   passes each complete sentence to `TextToSpeech`, minus Markdown symbols.
5. The exchange is saved through `ConversationRepository`: encrypted on the
   device and kept only as long as `config/history.json` allows (ADR-0011).

**Look (F2)**

```mermaid
sequenceDiagram
    actor User
    participant Screen as LookScreen
    participant VM as LookViewModel
    participant Motor as CameraMotor
    participant Cam as CameraPort (CameraX)
    participant UC as DescribeImage
    participant Ask as AskClaude
    Screen->>VM: start() (screen visible)
    VM->>Motor: move(RAISED)
    VM->>Cam: prepare()
    Cam-->>Screen: viewfinder surface
    User->>VM: wheel (pick question)
    User->>VM: PttDown
    VM->>Cam: capture()
    Cam-->>VM: upright, downscaled JPEG
    User->>VM: PttUp
    VM->>UC: invoke(image, question, look mode)
    UC->>Ask: user turn [image, question]
    loop each delta
        Ask-->>VM: ChatDelta (render over viewfinder)
    end
    Screen->>VM: stop() (screen hidden)
    VM->>Cam: release()
    VM->>Motor: move(STOWED)
```

1. The screen's lifecycle drives `start()` and `stop()`, so the camera is open
   only while Look is visible.
2. PTT down captures at once; PTT up sends the photo with the selected
   question through `DescribeImage`, which puts the image first and reuses
   `AskClaude` for modes, history and errors.
3. The adapter rotates pixels upright (sensor rotation plus configured
   correction) and downscales to the configured long edge before the image
   leaves `:hardware`.

**Duet pager (F5)**

```mermaid
sequenceDiagram
    participant CA as Browser (Duet web client)
    participant NL as NotificationListener
    participant VM as Pager ViewModel
    actor User
    CA->>NL: post notification
    NL->>NL: filter by browser package and Duet origin
    NL->>VM: DuetNotification
    VM-->>User: show card
    User->>VM: wheel to card, press PTT
    VM->>CA: fire the notification's own action or intent
```

1. A `NotificationListenerService` in `:hardware` keeps notifications from the
   configured browser package. `DuetNotificationFilter` in `:domain` keeps
   only alerts whose sub-text (the host the browser reports) is the Duet origin.
2. They become `DuetNotification` entities and render as pager cards
   (`:feature-duet`).
3. PTT on a card fires the notification's own action or content intent, after
   re-checking the live notification. The launcher never automates the browser
   or Duet's UI. Details and fallbacks: [duet-pager.md](duet-pager.md).

**Mode dial (F3)**

```mermaid
sequenceDiagram
    actor User
    participant In as HardwareInput
    participant VM as TalkViewModel
    participant Dial as ModeDial
    participant Store as ModeSelectionStore
    participant Cfg as SettingsRepository
    participant WT as WalkieTalkie
    User->>In: turn wheel
    In->>VM: WheelDown / WheelUp
    VM->>Dial: turn(+1 / -1)
    Dial->>Cfg: current modes (config order)
    Dial->>Store: select(next mode ID)
    Store-->>Dial: selectedModeId
    Dial-->>VM: DialPosition (mode name, 2/4)
    VM-->>User: mode chip + brief large flash
    User->>In: press PTT
    In->>VM: PttDown
    VM->>WT: pttDown(selected mode ID)
```

1. Modes come from configuration in the order listed; the dial wraps at both
   ends. Only the selected mode ID is persisted (DataStore, on the device),
   so editing `modes.json` never leaves stale copies of a mode behind. An ID
   that is no longer configured falls back to `defaultMode`.
2. The talk screen reads the selection synchronously at PTT down, so the
   answer always uses the mode that was on screen at the press.
3. Look answers with `look.modeId` when set, otherwise with the dial's mode,
   and shows that mode's name in its header.

**Motion gestures (F4)**

```mermaid
sequenceDiagram
    participant Act as MainActivity (started)
    participant MG as MotionGestures
    participant Acc as Accelerometer
    participant PD as PostureDetector
    participant TTS as QuietAwareTextToSpeech
    participant DND as NotificationSilencer
    participant UI as Navigation
    Act->>MG: run() while in the foreground
    MG->>Acc: samples(200 ms) if a gesture is on and battery saver is off
    loop each sample
        Acc-->>MG: AccelerationSample
        MG->>PD: update(sample)
    end
    PD-->>MG: PostureChanged(FACE_DOWN)
    MG->>TTS: quiet = true (stops speech)
    MG->>DND: silence() if allowed
    PD-->>MG: PostureChanged(MOVING)
    MG->>TTS: quiet = false
    MG->>DND: restore() (only its own change)
    PD-->>MG: PickedUp (after a 5 s rest)
    MG-->>UI: pickUps
    UI->>UI: show the home card
```

1. The sensor is registered only while the launcher is on screen and a
   gesture is enabled; battery saver pauses it (ADR-0012).
2. `PostureDetector` in `:domain` classifies rest, face-down and lifts from
   raw samples, so other devices only need a new adapter.
3. Quiet survives the screen turning off and ends at the first reading the
   other way up.
**Desk dock (F6)**

```mermaid
sequenceDiagram
    participant PM as PowerMonitor
    participant Nav as Navigation (:app)
    participant D as DockDashboard
    participant C as CalendarSource (iCal / CalDAV)
    participant N as DuetNotificationCenter
    participant B as GenerateBrief
    participant LLM as LlmGateway
    PM-->>Nav: charger connected
    Nav->>D: run() while the dock is visible
    D->>C: upcoming(now, now + lookahead)
    N-->>D: pending Duet cards
    D->>B: facts allowed by brief settings
    B->>LLM: one stateless request (no history)
    LLM-->>D: brief text
    PM-->>Nav: charger disconnected
    Nav->>D: leave dock (loops stop)
```

1. `dockTransitions` turns charger changes into enter and exit requests; the
   app follows them only from an idle walkie-talkie screen.
2. `DockDashboard` refreshes the calendar and the brief on their schedules and
   dims the screen after a quiet period, only while it runs.
3. Calendar credentials come from `CalendarAccountStore` (Keystore-sealed);
   the brief bypasses `AskClaude` so it never enters history (ADR-0014).

**Voice capture (F9)**

```mermaid
sequenceDiagram
    actor User
    participant VM as CaptureViewModel
    participant VC as VoiceCapture
    participant STT as SpeechToText (Vosk)
    participant Org as CaptureOrganizer
    participant LLM as LlmGateway
    participant Sinks as CaptureSinks
    participant Inbox as CaptureInbox
    User->>VM: hold PTT and ramble
    VM->>VC: pttDown()
    VC->>STT: listen(awaitStop)
    STT-->>VC: partial transcript (shown live)
    User->>VM: release PTT
    VM->>VC: pttUp()
    STT-->>VC: final transcript
    VC->>Org: organize(transcript, capture mode)
    Org->>LLM: stream(capture prompt + transcript)
    LLM-->>Org: JSON items
    Org-->>VC: tasks and notes, or failure
    alt organising failed
        VC->>VC: keep transcript as one note
    end
    loop each configured sink
        VC->>Sinks: deliver(capture)
        Sinks-->>VC: delivered, not set up, or failed
    end
    opt no sink delivered
        VC->>Inbox: add(capture)
    end
    VC-->>VM: items and per-sink results
```

1. `Dictation` records over the same `SpeechToText` port as the
   walkie-talkie. Captures never enter conversation history.
2. `ClaudeCaptureOrganizer` (`:data`) sends the transcript with a fixed
   prompt using the capture mode's model and effort, and parses a small JSON
   document. Due dates stay in the speaker's words.
3. Sinks run in the configured order: the encrypted on-device list, an HTTPS
   webhook and email-to-self. Their destinations live only on the device
   (ADR-0013). Nothing said is lost: a failed organise keeps the transcript
   as a note, and an undelivered capture stays on the device.

**Location reminders (F11)**

```mermaid
sequenceDiagram
    actor User
    participant RV as ReminderVoice
    participant Int as ReminderInterpreter
    participant H as HandleReminderCommand
    participant Loc as LocationSource
    participant Store as LocationReminderStore
    participant Mon as GeofenceMonitor
    participant Al as ReminderAlerts
    User->>RV: hold PTT, "when I get to the gym, remind me to stretch"
    RV->>Int: interpret(transcript, saved place names)
    Int-->>RV: remind(gym, arrive, "stretch")
    RV->>H: handle(command)
    opt save place or "here"
        H->>Loc: currentFix()
    end
    H->>Store: update(add reminder)
    Store-->>Mon: book changed, watcher needed
    loop while reminders wait
        Mon->>Loc: fixes(request from LocationPolicy)
        Loc-->>Mon: fix
        Mon->>Mon: GeofenceEvaluator (accuracy, hysteresis)
        opt crossed a circle
            Mon->>Al: alert(reminder, place)
            Mon->>Store: update(remove fired, record presence)
        end
    end
```

1. `ClaudeReminderInterpreter` sends the transcript and saved place names,
   never coordinates, and parses one JSON command.
2. Places are saved from a local fix, never geocoded. Places, reminders and
   presence are one sealed blob on the device (ADR-0017).
3. `LocationReminderService`, a `location` foreground service started while
   the launcher is visible, runs `GeofenceMonitor` until no reminder waits.
   `LocationPolicy` asks for rarer, cheaper fixes the farther the nearest
   place is, and on low battery.

**Plate-reader alerts (F13)**

`AlprWatcher` is a `GuardedFeature` (id `alpr`), so it runs inside
`GuardService` only while the guard is active. It downloads OpenStreetMap
ALPRs through `AlprMap` (Overpass) for a circle around a grid point, never
the fix, keeps them in the sealed `AlprCache`, and runs the pure
`AlprApproach` (near, facing you, ahead) on every fix. `AlprFixPolicy` paces
fixes by distance to the nearest camera and the power tier. Diagrams in
[ADR-0027](adr/0027-plate-reader-camera-alerts.md).

**Report a camera (F15)**

```mermaid
sequenceDiagram
    actor User
    participant VM as CameraReportViewModel
    participant Cam as CameraPort
    participant Loc as LocationSource
    participant R as CameraReporter
    participant Id as SurveillanceIdentifier
    participant N as MapNotes (OSM)
    User->>VM: hold PTT
    par
        VM->>Cam: capture()
    and
        VM->>R: locate()
        R->>Loc: currentFix()
    end
    User->>VM: release PTT
    VM->>R: check(photo, location)
    R->>Id: identify(photo), without waiting for the fix
    R-->>VM: ReportDraft (exact text, blockers)
    opt unsure, or adding detail
        User->>VM: hold PTT and speak
        VM->>R: withComment(draft, words)
    end
    User->>VM: wheel press
    VM->>R: prepareToPost(draft)
    R->>N: openNotesNear(fix)
    User->>VM: PTT to confirm
    VM->>R: post(draft)
    R->>N: create(point, text)
```

1. Claude gets the photo only; OpenStreetMap gets an area around the fix
   once the person moves to post, and the point and text only on confirm;
   nothing is stored (ADR-0021).
2. Claude's answer is read into closed sets and one cleaned line; OSM tags
   are built by `NoteComposer`, never copied from model output.
3. Unsure or "not a camera" answers need the person's own words before a
   post; `post` re-checks the draft against current settings.

**Panic button (F17)**

```mermaid
sequenceDiagram
    actor User
    participant HW as HardwareInput
    participant PB as PanicButton
    participant Loc as LocationSource
    participant Lanes as PanicDelivery (one lane per contact)
    participant S as PanicSender (ntfy / webhook)
    participant Store as PanicStore
    User->>HW: 5 PTT presses within 3 s
    HW->>PB: panicPresses fires
    PB-->>User: countdown (wheel cancels)
    PB->>Store: save ActiveAlert
    PB->>Loc: currentFix(3 s)
    PB->>Lanes: offer(ALERT)
    Lanes->>S: send, retry with backoff while offline
    loop every update interval until safe or max duration
        PB->>Loc: currentFix(fixTimeoutMs)
        PB->>Lanes: offer(UPDATE), replacing a waiting one
    end
    User->>PB: end(PIN)
    alt safe PIN
        PB->>Lanes: offer(SAFE)
    else duress PIN
        PB->>Lanes: offer(DURESS), updates continue hidden
    end
```

1. `panicPresses` and `PanicButton` are pure `:domain` code; the trigger is
   watched for the whole app by `CompanionApplication`, and the countdown and
   alert screens cover every other screen.
2. The R1 is data-only: messages go over HTTPS to the user's own contacts,
   never to emergency services, and every screen says so (ADR-0023).
3. `PanicService`, a sticky `location`/`dataSync` foreground service, keeps
   the alert running with the screen off and resumes it after a restart.

**Photo privacy guard (F16)**

```mermaid
sequenceDiagram
    participant Feat as Look (any CameraPort user)
    participant G as GuardedCameraPort
    participant P as SensitivePlaceCheck
    participant Cam as CameraXCameraPort
    participant R as PhotoRedactor
    participant D as SensitiveRegionDetector
    Feat->>G: capture()
    G->>P: check(CAMERA)
    alt inside a marked place
        P-->>G: Blocked
        G-->>Feat: CameraException(BLOCKED_HERE)
    else allowed
        G->>Cam: capture()
        Cam-->>G: photo
        G->>R: redact(photo)
        R->>D: detect(pixels, faces and plates)
        D-->>R: regions
        R-->>G: redacted photo, or PrivacyGuardException
        G-->>Feat: redacted photo, or CameraException(PRIVACY_GUARD_NOT_READY)
    end
```

1. The composition root binds `CameraPort` and `SpeechToText` to the
   guarded decorators, so every feature is covered (ADR-0022).
2. Detection runs YuNet and LPD-YuNet with ONNX Runtime on the CPU; models
   are downloaded on first use and pinned by SHA-256. The guard fails
   closed.
3. `SensitivePlaceCheck` reads one location fix on demand, only when a
   saved place is marked sensitive; there is no watcher.

## 6. Quality attribute scenarios

| Attribute | Scenario | Response |
|-----------|----------|----------|
| Performance | PTT release on Wi-Fi | First token on screen ≤ 2 s; streaming, no blocking UI work. |
| Modifiability | Port to another device | Replace `:hardware` key map and adapters only. |
| Security | Device lost | API key not extractable by copying storage (Keystore, non-exportable); revoke in console if lost or tampering is suspected. Hardening baseline in [security.md](security.md). |
| Availability | No network | Offline state in the header; questions, Look photos and voice captures queued encrypted and sent once online ([ADR-0018](adr/0018-cellular-data-saver-and-offline-queue.md)). |
| Testability | CI run | Domain and ViewModel tests run on JVM without a device. |

## 7. Cross-cutting concerns

- **Configuration:** layered defaults → `config/*.json` in repo (non-secret
  defaults) → on-device settings (DataStore). See [configuration.md](configuration.md).
- **Secrets:** API key (optional) entered on device, encrypted with an Android Keystore
  key. Never in source, Gradle files, logs or Android backups
  (`allowBackup=false` for secrets).
- **Logging:** Logcat only, no remote telemetry; prompts and responses are not
  logged in release builds.
- **Error handling:** domain returns typed results; UI shows short,
  glanceable errors with a PTT retry.
- **Accessibility:** large type, high contrast, every flow reachable without touch.

## 8. Technology choices

| Concern | Choice | Decision |
|---------|--------|----------|
| OS | Vanilla LineageOS 21 GSI, no Google apps, hardened | [ADR-0001](adr/0001-android-gsi-platform.md), [ADR-0006](adr/0006-hardened-degoogled-os.md) |
| Duet integration | Web client in IronFox via intents and notifications | [ADR-0007](adr/0007-duet-via-web.md) |
| App architecture | Kotlin, Compose, Clean Architecture modules, Hilt | [ADR-0003](adr/0003-kotlin-clean-architecture.md) |
| Claude access | Direct API from device, optional proxy later | [ADR-0004](adr/0004-direct-api-optional-proxy.md) |
| Your tools | MCP Streamable HTTP client on the device, or the API's MCP connector | [ADR-0016](adr/0016-your-own-tools-via-mcp.md) |
| Repo and license | Unlicense, docs in `docs/`, dot-dirs ignored | [ADR-0005](adr/0005-public-domain-and-repo-hygiene.md) |
| Claude SDK | Official Anthropic Java SDK (version pinned at scaffold time) | ADR-0004 |
| Persistence | Room 3 (history, per-message AES-GCM with a Keystore key, short retention), DataStore (settings) | ADR-0003, [ADR-0011](adr/0011-encrypted-conversation-history.md) |
| Speech | Vosk on-device STT with a SHA-256-pinned, downloaded model; Android `TextToSpeech` with an F-Droid engine | [ADR-0009](adr/0009-offline-speech.md) |
| Camera | CameraX, adapter-owned lifecycle, upright downscaled JPEGs | ADR-0003, [ADR-0010](adr/0010-camera-and-look.md) |
| Motion gestures | Platform accelerometer, posture logic in `:domain`, foreground-only sensing, system Do Not Disturb | [ADR-0012](adr/0012-motion-gestures.md) |
| Voice capture | Claude organises transcripts into JSON items; local, webhook and email sinks; destinations sealed on the device | [ADR-0013](adr/0013-voice-capture-and-sinks.md) |
| Calendar | Private iCal link or CalDAV over HTTPS, parsed with biweekly; account sealed with a Keystore key | [ADR-0014](adr/0014-desk-dock-and-calendar.md) |
| Panic button | Data-only alerts over HTTPS to ntfy topics or JSON webhooks; PBKDF2 PIN hashes; setup sealed with its own Keystore key | [ADR-0023](adr/0023-panic-and-duress-button.md) |

## 9. Deployment

- Debug and release APKs built with Gradle; installed with `adb install`.
- No app-store distribution planned. Forkers build their own signed APK with
  their own keystore (git-ignored).
- CI (GitHub Actions, later): build, lint, unit tests on every PR.

## 10. Open architecture questions

1. ~~Proxy timing for tools/MCP.~~ Decided: no proxy; the launcher runs MCP
   tools itself or through the API's MCP connector (ADR-0016). F8 may still
   want one.
2. PTT delivery: plain `KeyEvent` vs. accessibility service vs. root input
   reader. Decided after key-code capture on real hardware.
3. Camera motor control requires root via sysfs. It sits behind the optional
   `CameraMotor` port (ADR-0010), which writes the node only if the device
   allows it and never runs `su`, since root conflicts with the hardening
   baseline (ADR-0006).
4. ~~Speech-to-text engine without Google.~~ Decided: Vosk on the device (ADR-0009).
