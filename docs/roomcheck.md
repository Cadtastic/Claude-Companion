# Hotel room check

A quick, passive check of a hotel room or rental for likely hidden cameras
and for fake Wi-Fi (F18, [ADR-0024](adr/0024-hotel-room-check.md)).

## Use it

1. Open **⚙ Settings › Room check**. The first time, allow location:
   Android only shows nearby Wi-Fi to apps with location access. The check
   never reads your position.
2. For the best result, join the room's Wi-Fi first, so devices on it can
   be checked too.
3. Press PTT (or tap **Check this room**). The scan takes about 6 to 10
   seconds. Scroll with the wheel.
4. Findings appear strongest first, then Claude explains them and suggests
   what to do.

| Label | Means |
|-------|-------|
| **Likely** | A strong sign, such as a camera maker's hotspot, a device offering live video, or an open copy of the network you're on. |
| **Possible** | Two weak signs together, or two networks that share a name but not their security. |
| **Weak hint** | One weak sign, such as a smart-home chip maker or "cam" in a name. |

```mermaid
sequenceDiagram
    actor You
    participant R1 as Room check
    participant Air as Nearby Wi-Fi
    participant LAN as Joined network
    participant C as Claude
    You->>R1: press PTT
    par
        R1->>Air: ordinary Wi-Fi scan
    and
        R1->>LAN: listen for mDNS and SSDP, one discovery query each
    end
    R1->>You: findings with reasons
    R1->>C: kinds, reasons, makers, signal (no addresses)
    C-->>You: what it likely is and what to do
```

## What it looks at

- **Wi-Fi access points nearby.** The first half of the address (the
  maker prefix) is compared with camera makers and camera chip makers.
  Names are compared with set-up hotspot patterns such as `EZVIZ_…` and
  `MV12345678` (V380 cameras), and with camera words.
- **Devices on the network you joined** that announce themselves over mDNS
  (the way printers and speakers do) or SSDP (UPnP): video services such as
  RTSP, HomeKit cameras and doorbells, and camera-like names or server
  strings.
- **Look-alike networks:** the same name with weaker security, such as an
  open network named like the hotel's password network. Avoid joining it,
  and prefer mobile data for anything sensitive.

## What it can't see

- Cameras that are wired, record to a memory card only, are switched off,
  or are on a different network that is hidden from scans.
- Devices on the joined network that stay quiet. Many hotel networks block
  devices from seeing each other, so this part can come back empty.
- So a clean result is not proof. A quick look at smoke detectors, clocks,
  chargers, picture frames and anything facing the bed or shower is still
  worth it.

## Passive by design

The check never contacts a device. The Wi-Fi scan is the same ordinary
scan the Wi-Fi settings page runs. On the joined network it listens to the multicast groups and, unless
`sendDiscoveryQueries` is off, sends the same two multicast discovery
messages any phone sends to find a printer or TV. It never connects to a
device, never opens its web page and never scans ports.

## Privacy

- The scan results stay on the device and are not saved.
- Claude receives a short summary: kinds of finding, reasons, maker names
  and signal strength. MAC and IP addresses are never sent. Network and
  device names are left out unless `shareNamesWithClaude` is on, because a
  hotel's network name says where you are.
- Set `explainWithClaude` to `false` to keep everything on the device.

Settings are in [configuration.md](configuration.md#room-check).
