# Report a camera

Seen a licence plate reader on a pole, or a camera watching the street?
**Report a camera** (F15) adds it to [OpenStreetMap](https://www.openstreetmap.org)
as a public note, so mappers can put it on the map, and so tools that warn
about ALPRs can find it. Claude helps you tell what it is; you write and
approve the note. The design is in
[ADR-0021](adr/0021-report-a-camera-to-openstreetmap.md).

## Setting up

1. Open **⚙ Settings › Report a camera**.
2. Allow the camera, and precise location **while using the app**.
   Background location is never needed.
3. To add your own words, the speech model must be ready (it downloads on the
   walkie-talkie screen, see [configuration](configuration.md#speech)).

No account is needed: notes are posted anonymously.

## Reporting

Stand where you can see the camera.

| Step | Buttons | Touch |
|------|---------|-------|
| Photograph it | Hold PTT, release | Hold the white button |
| Read the draft | Wheel scrolls | Swipe |
| Add your own words | Hold PTT and speak | Hold the white button |
| Post | Press the wheel, then PTT | **Post…**, then **Post** |
| Back out | Wheel (or wait 30 s) | **Back** |
| Start over | | **Retake** |

```mermaid
flowchart TD
    A[Hold PTT: photo and location] --> B[Claude looks at the photo]
    B --> C{What is it?}
    C -- "ALPR or camera" --> D[Draft note shown]
    C -- "Unsure or not a camera" --> E[Say what you see in your own words]
    E --> D
    D --> F{Location good enough?}
    F -- "No" --> G[Press the wheel to retry]
    G --> F
    F -- "Yes" --> J[Press the wheel: look for notes nearby]
    J --> H[Post publicly here?]
    H -- "PTT" --> I[Posted, link shown]
    H -- "Wheel or timeout" --> D
```

The screen shows the note **exactly as it will be posted**. For example:

```text
Surveillance camera here: an automatic licence plate reader (ALPR).
Reported from where I stood, within about 6 m of this point.
In my words: two cameras on the pole at the gas station exit, facing the road
AI description of my photo (high confidence): Black camera on its own pole with a small solar panel above it.
Suggested tags: man_made=surveillance; surveillance:type=ALPR; camera:type=fixed; camera:mount=pole; manufacturer=Flock Safety
Seen in person. The photo was checked with an AI assistant, and I read this note before posting it.
#surveillance
```

### Things that stop a post

- **Claude isn't sure**, or thinks it is not a surveillance camera: hold PTT
  and say what you see. Your words are what the note is based on.
- **Location too rough or missing**: step into the open and press the wheel
  to try again. By default the fix must be within 25 m.
- **A camera note is already open nearby**: the screen asks whether it is
  the same camera. You can still post, for example for a second camera on
  the same pole, but please don't report the same one twice.

### Good reports

OpenStreetMap notes are read by volunteers. They treat notes written by AI
without a person checking them as spam, so:

- Only report what you can see yourself, from a public place.
- Read the draft. If Claude got it wrong, say so in your own words or retake.
- Add something a mapper can use: which side of the road, which pole, which
  way it points, and whether there are several.

## Privacy

| What | Goes to | When |
|------|---------|------|
| The photo | Claude | When you release PTT. It is not uploaded to the map and not saved. |
| Your location | OpenStreetMap | When you press the wheel to post, an area of about 100 m around you, to find notes already there. The exact point only when you confirm. Claude never gets it. |
| Your words | OpenStreetMap, in the note text | Only when you confirm a post. Speech is recognised on the device. |

- A note is public and permanent. Its position shows that someone stood
  there at about that time. If that matters, post later from a computer
  instead.
- Notes are anonymous, but OpenStreetMap sees this device's internet
  address, as any website does.
- Try not to include faces or licence plates in the photo. Claude is asked
  not to describe them, and the photo is not kept.

## When it goes wrong

| Message | What to do |
|---------|------------|
| OpenStreetMap won't take an anonymous note here | The spot is in a moderation zone, or the connection is blocked. Post the note from an account on openstreetmap.org. |
| Too many notes from this connection | Wait a while. |
| Connection failed | The note may or may not have been posted. Check the map (or for "Is it this camera?" on a new try) before posting again. |
| Couldn't check for notes nearby | Posting still works; check the map for an existing note first if you can. |

## Settings

Tuned in `config/camerareport.json`, see
[configuration](configuration.md#report-a-camera). To try it without
touching the real map, point `apiBaseUrl` at the OpenStreetMap development
server, `https://master.apis.dev.openstreetmap.org/api/0.6/`, and
`noteWebUrl` at `https://master.apis.dev.openstreetmap.org/note/`.
