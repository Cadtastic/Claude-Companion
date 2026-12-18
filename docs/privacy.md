# Privacy guard

The privacy guard (F16) keeps two things from leaving the R1 by accident:

- **Faces and number plates in photos.** Before a Look photo is sent to
  Claude, queued for later or saved in history, the R1 finds faces and
  plates on the device and covers them with solid boxes.
- **Photos taken in places you mark sensitive.** Inside one of them the
  camera stays off, and optionally the microphone too.

Nothing about this uses Google services or a server. The design is in
[ADR-0022](adr/0022-photo-privacy-guard.md); settings are in
[configuration.md](configuration.md#privacy-guard).

## Set up

1. Open **⚙ Settings › Privacy guard**. The detection models (about 4 MB)
   download the first time you open Look, or now with **Download models
   now**. Until they are ready, Look keeps photos on the device and shows
   "Privacy guard not ready".
2. To mark a sensitive place, first save it by voice: **⚙ Settings › Places
   and reminders**, hold PTT and say "remember this place as the clinic".
3. Back in **Privacy guard**, switch the place on under **Sensitive places**.
   Allow location while using the app if asked.

## What happens

```mermaid
sequenceDiagram
    actor User
    participant Look
    participant Guard as Privacy guard
    participant Loc as Location
    participant Claude
    User->>Look: open Look
    Look->>Guard: prepare
    opt a place is marked sensitive
        Guard->>Loc: one fix, reused for 30 seconds
    end
    Guard-->>Look: allowed, models ready
    User->>Look: press PTT
    Look->>Guard: capture
    Guard->>Guard: find faces and plates, cover them
    Guard-->>Look: redacted photo
    Look->>Claude: redacted photo and question
```

- **Inside a marked place** Look shows "Camera is off in this sensitive
  place" and turns the camera back down. With `microphone` in
  `blockInSensitivePlaces`, talking shows "Microphone is off in clinic".
- **When the R1 can't tell where it is** (no permission, no fix, poor
  accuracy), photos are allowed by default and still redacted. Set
  `whenLocationUnknown` to `block` to refuse instead.
- **If a photo can't be checked** (models missing, a decode error), it is
  dropped, never sent unchecked.

## Limits

- Detection misses things: tiny, turned or covered faces, and plates that
  look unlike the plates the model was trained on (Chinese plates; US plates
  are unverified). Treat the guard as a safety net, not a guarantee.
- Claude can't read a plate or describe a face you meant to ask about. Turn
  `plate` or `face` off in `redact`, or `redactPhotos` off, for that.
- Screens and documents are not covered.
- Places marked sensitive are matched by circle, the same circle as the
  reminder place. GPS indoors can be off by more than the radius; a fix
  whose uncertainty touches the circle counts as inside.

## Privacy

- Photos are decoded, checked and re-encoded in memory. The re-encoded JPEG
  has no EXIF data.
- The models are fetched over HTTPS from the OpenCV model zoo and checked
  against pinned SHA-256 hashes before use.
- The list of sensitive places stores random place IDs only; names and
  coordinates stay in the encrypted reminders store.
- Location is read only when the camera or a guarded microphone is about to
  be used and a place is marked. There is no background tracking.
