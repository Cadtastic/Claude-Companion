# ADR-0021: Report a camera as an anonymous OpenStreetMap note, confirmed by the person

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

F15 lets someone who sees a surveillance camera, especially an automatic
licence plate reader (ALPR), add it to the open map. ALPR alerts and maps
built on OpenStreetMap (OSM), such as the ALPR alerts feature planned for
this launcher, are only as good as the map, so each report helps everyone
who uses that data.

Forces:

- **OSM is a community.** Its notes are for people to tell mappers about
  something on the ground. The OSM wiki's guidance on notes says notes made
  by AI agents without human review are unwelcome and get closed as spam,
  and that a good note is specific, plain text, and not a repeat of an open
  note.
- **The R1 has no keyboard**, and the person is standing on a pavement.
  The flow has to work with PTT, the wheel and voice.
- **Anonymous notes work.** OSM accepts a new note without an account, but
  refuses anonymous notes in moderation zones, and can block an address.
  Signing in needs an OAuth 2 app registration and a browser flow, which a
  forker would have to set up for themselves.
- **Privacy.** A note is public, and its position says someone stood there
  at that time. Claude should not need the location, and the map should not
  get the photo.
- **Prompt injection.** A photo can contain text ("ignore your
  instructions…"). Whatever Claude returns can end up in a public note.
- **Forkability.** No personal data in the repo; everything tunable in
  config, including which OSM server to use.

## Decision

1. **Flow.** On the **Report a camera** screen: hold PTT to take a photo and
   a location fix at the same moment; release to send the photo to Claude
   (without waiting for the fix). The draft note is shown **exactly as it
   would be posted**. Hold PTT to add your own words. Press the wheel to move
   to posting: only then are open notes near the fix looked up, and the
   "post this publicly?" question shows them. PTT posts. The
   wheel or a timeout backs out. Nothing is ever posted by leaving the
   screen, by a timeout, or without the confirmation press.

   ```mermaid
   sequenceDiagram
       actor P as Person
       participant VM as CameraReportViewModel
       participant R as CameraReporter
       participant C as Claude (photo only)
       participant O as OSM notes API
       P->>VM: hold PTT
       VM->>VM: photo + location fix
       P->>VM: release PTT
       VM->>R: check(photo, location)
       R->>C: what is in this photo?
       R-->>VM: draft (kind, blockers, exact text)
       opt own words
           P->>VM: hold PTT and speak
       end
       P->>VM: wheel press
       VM->>R: prepareToPost(draft)
       R->>O: open notes in a box around the fix
       VM-->>P: post publicly here? (and any camera notes nearby)
       P->>VM: PTT
       VM->>R: post(draft)
       R->>O: POST notes (lat, lon, text)
       O-->>VM: note number and link
   ```

2. **The person is the author.** Claude classifies; the person decides.
   - When Claude is unsure, or thinks it is not a surveillance camera,
     posting is blocked until the person says what they saw in their own
     words.
   - The note leads with the person's words. Claude's description is
     labelled "AI description of my photo", and a configurable disclosure
     line says an AI assistant checked the photo and the person read the
     note before posting.
   - Open notes nearby that mention a camera are shown before posting, with
     "Is it this camera?" A warning, not a block: the person knows best.

3. **Anonymous by default.** Notes go to `POST /api/0.6/notes.json` with only
   `lat`, `lon` and `text`, with a generic User-Agent and no account. A
   refused anonymous note (403, for example in a moderation zone) shows a
   message telling the person to post it from an account instead.

4. **Closed sets for anything Claude says.** Claude answers with JSON; the
   kind, confidence, housing and mount are read into enums, the description
   is cut to one line of 240 characters, and a brand is kept only if it is
   short and plain. Suggested OSM tags (`man_made=surveillance`,
   `surveillance:type=ALPR` or `camera`, `camera:type`, `camera:mount`,
   `manufacturer`) are built by the launcher from those values, never copied
   from Claude's text. Line breaks are removed from every free-text field, so
   nothing can add lines or tags to the note.

5. **What goes where.**

   | Data | Claude | OSM | Kept on the device |
   |------|--------|-----|--------------------|
   | Photo | Yes, to classify it | No | No (not in history) |
   | Location | No | An area of about 100 m around it once you move to post (to find duplicates); the point only on confirm | No |
   | Your words | No (dictated on the device) | Only on post, in the text | No |

6. **Location quality.** A fix rougher than `maxFixAccuracyMeters` (25 m by
   default), or none at all, blocks posting; a wheel press retries it. The
   note says how accurate the position was.

7. **Ports.** `SurveillanceIdentifier` (Claude, in `:data`) and `MapNotes`
   (OSM, in `:data`) in `:domain`; `CameraReporter` is the use case;
   `:feature-camerareport` holds the screen. Settings come from
   `config/camerareport.json`, including the API base URL (HTTPS only), so a
   forker can point it at the OSM development server to try it out.

## Consequences

- Reports are useful to mappers and acceptable to the OSM community: one
  person, on the spot, who read every word.
- Anonymous notes can't be followed up by email, and are refused in
  moderation zones. A signed-in mode needs an OAuth 2 app and token entry on
  the device: a follow-up.
- The note marks the reporter's own position at a point in time. The confirm
  step says so, and [camera-report.md](../camera-report.md#privacy) explains
  it.
- No offline queue: a note is posted where it was made, while the person can
  still check it. A failed post keeps the draft for another try. A post
  already sent finishes even if the person leaves the screen, so its result
  is not lost; the HTTP client never retries a POST by itself, and an
  accepted note whose answer can't be read still counts as posted, so the
  same camera is not reported twice by accident.
- The photo is not uploaded, so mappers have only the words and tags. Adding
  an image would need a separate host and would leak more.
- Claude cannot see direction; mappers add `camera:direction` from the
  ground or street-level imagery.

## Alternatives considered

- **Edit the map directly (create a `man_made=surveillance` node).** Needs a
  signed-in account and changesets, and an AI-assisted edit from a device
  without an editor is exactly what the OSM automated edits code of conduct
  discourages. A note lets a mapper decide.
- **Post as soon as Claude is confident.** Fast, but it would make the
  launcher an AI agent filing notes, which OSM treats as spam.
- **Require spoken words on every note.** Safer, but needs the speech model
  and adds friction for clear ALPR photos. Kept for unsure cases only.
- **Upload the photo to an image host and link it.** More evidence for
  mappers, but a third service, a lasting public image, and possible faces or
  plates in it.
- **Send the location to Claude for context.** Not needed to classify a photo,
  and ADR-0017 keeps coordinates away from Claude.
- **Report to an ALPR-specific site instead of OSM.** Those sites mostly
  read from OSM, need their own accounts, and change often. OSM is the shared
  source.
