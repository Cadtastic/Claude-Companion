# ADR-0024: A passive hotel room check for cameras and look-alike Wi-Fi

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

Travellers worry about hidden cameras in hotel rooms and rentals, and about
fake ("evil twin") Wi-Fi networks that copy the hotel's name. The R1 has
Wi-Fi and Claude, but no root, no monitor mode and no thermal or lens
detector (ADR-0006). The research for the security wave rated this "partly"
feasible:

- **What a phone can see:** access points nearby (`WifiManager` scans, four
  per two minutes in the foreground), and devices on the joined network that
  announce themselves over mDNS and SSDP.
- **What it cannot see:** Wi-Fi client devices on other networks (Android
  can't capture probe requests or other stations' traffic), wired or
  SD-card-only cameras, and the MAC addresses of devices on the joined
  network (`/proc/net/arp` is closed to apps since Android 10).
- **Limits on behaviour:** the project rules out active probing, port scans
  and connecting to other people's devices. The check must stay passive.

## Decision

Build F18 as a one-shot check, started by the user, that lists findings
locally and then asks Claude to explain them.

```mermaid
flowchart LR
    U(["PTT or Check"]) --> R[RunRoomCheck]
    R --> W["WifiScanner<br/>AndroidWifiScanner"]
    R --> L["LanDiscovery<br/>MulticastLanDiscovery"]
    W --> A[RoomAnalyzer]
    L --> A
    A --> S["Findings on screen"]
    S --> E["ExplainRoomReport<br/>(thin summary)"]
    E --> C["Claude API"]
```

- **Signals (all in `config/roomcheck.json`):**
  - **Camera makers' access points.** IEEE MA-L prefixes of camera makers
    (Hikvision, Dahua, EZVIZ, Reolink, Wyze, Ring and others) are strong;
    camera chip and smart-home makers (SigmaStar, Ingenic, Goke, Tuya) are
    weak. Randomised addresses (locally administered bit) carry no maker.
    The shipped list was extracted from the IEEE registry as bundled in
    `netaddr` 1.3.0; it is factual data, not code.
  - **Set-up hotspot names.** Many cameras run their own hotspot for set-up:
    EZVIZ uses `EZVIZ_<serial>` and V380 cameras `MV<digits>`, per their
    manuals. Generic patterns (camera words, DVR/NVR, brand names) are weak.
  - **Devices on the joined network.** mDNS service types that carry video
    (`_rtsp._tcp`, `_axis-video._tcp`, `_psia._tcp`), HomeKit accessories
    whose `ci` category is 17 (camera) or 18 (doorbell), and SSDP `SERVER`
    strings and names that match the patterns.
  - **Look-alike networks.** The same name with security that differs in a
    way that matters: an open copy of a password network, or a password
    copy of an enterprise one. Strong when it copies the joined network,
    and called out when the device is connected to the weaker copy itself.
    Open versus Enhanced Open is not flagged; anyone can join both.
- **Scoring:** strong reasons weigh 3, look-alikes of other networks 2,
  weak reasons 1; the sum gives Likely (3+), Possible (2) or Weak hint (1).
  `RoomAnalyzer` is a pure function in `:domain`.
- **Passive means:** the Wi-Fi scan is the ordinary scan the settings page
  runs (Android may send its usual broadcast probe requests; the launcher
  never joins or contacts a network). On the joined network
  the launcher listens on the mDNS and SSDP multicast groups and, with
  `sendDiscoveryQueries` (on by default), sends one mDNS one-shot query and
  one SSDP M-SEARCH: the same multicast discovery every phone sends to find
  a printer or TV. It never connects to a device, never fetches the SSDP
  `LOCATION` description, and never scans ports. Turning
  `sendDiscoveryQueries` off makes it listen-only.
- **Untrusted text:** names come from whoever runs a network or device.
  Before a name is sent it is put on one quoted line with control,
  separator, bidi and quote characters removed, and MAC-like hex runs are
  masked, since many names are derived from hardware addresses. SSDP
  devices get no name at all, because their `USN` is often MAC-derived.
- **Claude's part:** `ExplainRoomReport` sends one stateless request (not
  in the conversation history) with kinds of finding, reasons, maker names,
  signal strength and scan status. MAC and IP addresses never leave the
  device. Network and device names are withheld unless
  `shareNamesWithClaude` is on, because they can reveal where the user is
  staying. Names that are sent are quoted on one line and marked
  untrusted, since anyone can name a network.
- **Permissions:** precise location while in use (Android's condition for
  Wi-Fi scan results), plus the normal permissions `ACCESS_WIFI_STATE`,
  `CHANGE_WIFI_STATE` and `CHANGE_WIFI_MULTICAST_STATE`. The check reads no
  position.
- **Modules:** ports `WifiScanner` and `LanDiscovery` in `:domain`; the
  mDNS and SSDP codecs and the multicast listener are plain JVM in `:data`;
  `AndroidWifiScanner` in `:hardware`; `AndroidMulticastAccess` (Wi-Fi
  socket binding and multicast lock) in `:data-android`; the screen in
  `:feature-roomcheck`, opened from **⚙ Settings › Room check**.

## Consequences

- No standby cost: nothing runs until the user starts a check and nothing
  keeps running after it. It is therefore not a guarded feature under the
  security guard (ADR-0020), which exists for features that run in the
  background.
- A clean result does not mean a clean room. The screen and Claude's prompt
  say so and suggest a quick physical look. Hits are often innocent (the
  building's CCTV, a neighbour's doorbell, smart plugs); confidence labels
  and Claude's explanation are there to put them in context.
- Forkers tune or extend every list in `config/roomcheck.json`; on-device
  overrides replace a list as a whole.
- Unverified on the R1: whether the GSI delivers scan results and
  multicast on this Wi-Fi chip, whether port 5353 can be shared with the
  system's own mDNS responder (the listener uses address reuse and the
  one-shot query still works if it can't), and how many hotel networks
  isolate clients so that nothing announces itself.
- Follow-ups: ONVIF WS-Discovery (UDP 3702) `Hello` listening; IEEE MA-M and
  MA-S prefixes; refreshing the vendor list from the IEEE registry with a
  script.

## Alternatives considered

- **Port scanning or fetching device pages.** Finds more cameras, but it
  is active probing of devices the user doesn't own; ruled out by the
  project's rules and the research doc.
- **Android `NsdManager`.** Discovers one service type per call, needs
  separate resolve calls, and hides the responder's TXT and address details
  inconsistently across versions. A small codec gives one bounded,
  testable path for both mDNS and SSDP.
- **A bundled full IEEE OUI database.** About 35,000 entries for a lookup
  that only cares about a few dozen camera makers; a short, reviewable list
  in config is easier to audit and fork.
- **Camera lens glint or infrared detection with the R1 camera.** Possible
  in principle, but unreliable on this sensor and a separate feature.
- **Running in the background as a guarded feature.** A room check answers
  a question at a moment in time; continuous scanning would cost battery
  for no added value.
