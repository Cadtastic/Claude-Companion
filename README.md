# Claude Companion for the Rabbit R1

Turn a Rabbit R1 into a pocket Claude companion. The R1 is flashed to a
de-Googled, hardened Android image, runs Claude Duet in a hardened browser,
and gets a custom home-screen launcher that puts Claude on the R1's own
hardware: the push-to-talk button, the scroll wheel, the rotating camera and
the motion sensors.

> **Status: early planning.** Requirements, architecture and the flashing
> runbook are written. Launcher code has not landed yet. See
> [docs/roadmap.md](docs/roadmap.md).

## Why

The R1 has hardware a phone doesn't: a physical talk button, a wheel you can
use without looking, a camera that flips around and a small desk-friendly
shape. On its stock software it is mostly a chatbot in a box. This project
keeps the hardware and swaps the brain for Claude:

- **Claude Duet** runs from its web client in a hardened browser. Duet runs
  on Anthropic's cloud, so the R1's modest chip is not a problem. Duet has no
  public API, so this project does not try to drive it; it opens it and, where
  possible, surfaces its notifications.
- **No Google.** The R1 runs a vanilla LineageOS image with no Google apps,
  Play services or root, hardened along the lines of GrapheneOS as far as the
  hardware allows. See [docs/security.md](docs/security.md) for what that does
  and doesn't protect against.
- **Everything hardware-native** comes from our launcher, which calls the
  Claude API directly.

## How it fits together

```mermaid
flowchart TB
    subgraph R1["Rabbit R1 (de-Googled Android 14 GSI)"]
        HW["PTT · wheel · camera · sensors"]
        L["Claude Companion launcher<br/>(this repo)<br/>home cards, voice, vision"]
        BR["Hardened browser (IronFox)<br/>Claude Duet at claude.ai/duet"]
        HW --> L
        L -- "opens via intent,<br/>reads notifications" --> BR
    end
    L -- HTTPS --> API["Claude API<br/>(your key)"]
    BR -- HTTPS --> DUET["Anthropic cloud<br/>(Duet)"]
```

## Planned features

| # | Feature | What it does |
|---|---------|--------------|
| 1 | Walkie-talkie Claude | Hold PTT, speak, get a streamed on-screen and spoken answer |
| 2 | Look | Point the camera and ask about what it sees; document capture mode |
| 3 | Mode dial | The wheel picks a persona or model before you press PTT |
| 4 | Gestures | Face-down mutes, picking it up shows a briefing card |
| 5 | Duet approval pager | Duet's approval requests as cards; wheel to review, PTT to approve |
| 6 | Desk dock mode | While charging: brief, next meeting, active Duet tasks |
| 7 | Away from Wi-Fi | Works on a SIM as a standalone Claude pager |
| 8 | Dev pager | PR, CI and coding-session status on the wheel |
| 9 | Voice capture | Ramble into PTT and get tasks or notes filed where you keep them |
| 10 | Your own tools | Claude uses your own MCP servers, asking before actions |
| 11 | Location reminders | GPS-triggered reminders |
| 12 | Security guard | One switch for the privacy and security features, off at home |
| 13 | Plate-reader alerts | A spoken warning when you approach a mapped licence plate reader facing you |
| 15 | Report a camera | Photograph an ALPR or CCTV camera; Claude helps identify it; you post an OpenStreetMap note |
| 16 | Photo privacy guard | Faces and plates hidden on the device before photos leave; camera off in places you mark |
| 18 | Hotel room check | Scan a hotel room's Wi-Fi and network for likely cameras and fake Wi-Fi |

Details and open questions for each are in [docs/features.md](docs/features.md).

## Getting started

1. **Flash the R1.** Follow [docs/flashing.md](docs/flashing.md). It covers the
   backup, the official bootloader unlock, flashing the de-Googled Android GSI
   and how to go back to stock. Flashing voids the warranty and wipes the
   device.
   The [setup script](docs/setup-script.md) can run steps 1 to 3 for you,
   pausing where you are needed; try its `--dry-run` first.
2. **Harden it.** Work through the checklist in
   [docs/security.md](docs/security.md).
3. **Check the hardware on your unit.** Capture your key codes and pick a
   screen density, as described in [docs/configuration.md](docs/configuration.md).
4. **Open Duet** at `claude.ai/duet` in IronFox and sign in, if you want
   Duet. Duet needs an eligible Claude plan and is not offered in every
   country.
5. **Build and install the launcher.** Instructions will land with the first
   launcher release.

### What you need

- A Rabbit R1.
- A computer with Android platform-tools (`adb`, `fastboot`), Python 3 and
  [mtkclient](https://github.com/bkerler/mtkclient).
- Optionally, an [Anthropic API key](https://console.anthropic.com/) for the
  launcher's own Claude features (talk, Look and others). Duet doesn't use it.
- Optionally, a Claude plan that includes Duet.

## Forking and making it yours

Nothing in this repo is tied to one person or one device. Your API key, key
codes, models, personas and integrations are all configuration that lives on
your device or in git-ignored local files, never in the source. See
[docs/configuration.md](docs/configuration.md).

## Documentation

All maintained documentation lives in [docs/](docs/README.md):

- [Product requirements (PRD)](docs/prd.md)
- [Architecture requirements (ARD)](docs/ard.md)
- [Architecture decision records](docs/adr/README.md)
- [Features](docs/features.md)
- [Roadmap](docs/roadmap.md)
- [Flashing runbook](docs/flashing.md)
- [Security and hardening](docs/security.md)
- [Configuration](docs/configuration.md)
- [Contributing and repo conventions](docs/contributing.md)
- [Changelog](docs/changelog.md)

## Disclaimer

This is an independent community project. It is not affiliated with or
endorsed by Rabbit Inc. or Anthropic. Unlocking and flashing your device is
at your own risk.

## License

Released into the public domain under [the Unlicense](LICENSE). Copy it, fork
it, sell it, no attribution needed.
