# ADR-0026: Unknown tracker detection from passive Bluetooth scans

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

Android's own unknown tracker alerts ship inside Google Play services, so a
de-Googled R1 ([ADR-0006](0006-hardened-degoogled-os.md)) has none. Someone
could slip an AirTag, SmartTag, Tile or Find Hub tag into a bag and follow
the owner without any warning. The R1 has a Bluetooth LE radio, GPS and a
3.45 Wh battery ([battery.md](../battery.md)), so detection must be passive
and cheap.

Trackers announce themselves in public advertisements:

| Family | Format | Says if its owner is near? | Address changes |
|--------|--------|----------------------------|-----------------|
| IETF DULT (Apple, Google, Samsung, others) | service data `0xFCB2`: network id, near-owner bit | yes | 24 h when separated, 15 min near the owner |
| Apple Find My | manufacturer `0x004C`, type `0x12`; length `0x19` separated, `0x02` near owner | yes | 24 h separated, 15 min near |
| Google Find Hub | service data `0xFEAA`, frame `0x41` in unwanted-tracking protection, `0x40` otherwise | yes | about 24 h in protection, about 17 min otherwise |
| Samsung SmartTag | service data `0xFD5A` | no | often |
| Tile | service UUID `0xFEED` | no | fixed |

Sources: [draft-ledvina-apple-google-unwanted-trackers](https://datatracker.ietf.org/doc/html/draft-ledvina-apple-google-unwanted-trackers-03)
(advert layout, network ids, non-owner sound service), Google's
[Find Hub Network accessory specification](https://developers.google.com/nearby/fast-pair/specifications/extensions/fmdn),
and published research on Tile ([arXiv 2510.00350](https://arxiv.org/html/2510.00350v1))
and SmartTag ([arXiv 2210.14702](https://arxiv.org/pdf/2210.14702.pdf)).

Open-source detectors exist, but AirGuard's licence is unclear for an
Unlicense repo and others are GPL ([ADR-0005](0005-public-domain-and-repo-hygiene.md)).

## Decision

- **Write our own**, from the published formats above. No code is copied
  from AirGuard, ICdetection or any other detector.
- **A guarded feature.** `UnknownTrackerWatch` (domain) implements
  `GuardedFeature` (id `trackers`) and joins the guard's set from its own
  Hilt module, so the master switch, auto-off at home and the critical
  battery pause ([ADR-0020](0020-security-guard-master-switch.md)) all
  apply, and `guard.json` `features.trackers` switches it alone.
- **Recognise, then follow.** `TrackerAdvertParser` turns an advert into a
  sighting (kind, separated or near owner, whether it can play a sound).
  Tags that say their owner is near are skipped by default (they are a
  companion's, not a stalker's). `FollowingDetector` keeps a track per tag
  and the distinct places it was heard, using the device's own fixes. A tag
  is a suspect once it has been heard at 3 places at least 250 m apart,
  spread over 500 m, across 30 minutes. A tag that stays put (a neighbour's
  keys) never gathers places, so it never alerts. Every number is in
  `config/trackers.json`.
- **Address changes are linked only when unambiguous.** A new address starts
  its own track. After a minute (plus the scan pause in the saver tier), it joins the one
  same-kind tag that went quiet within a minute before it appeared and has
  not been heard since, and only if no other tag of that kind was around.
  Two tags heard together are never merged. The older track keeps its id,
  so an alert is updated rather than repeated.
- **Places only from fixes taken while the tag is heard.** A fix and a
  sighting pair up only within `pairWindowMs` (1 minute) of each other, so a
  tag you leave behind, or have not reached yet, never gets your new
  position. Driving away from a stranger's tag does not make it a suspect.
- **Low power by design.**
  - The radio filters for the five formats itself, so the CPU wakes only for
    tags and Android keeps delivering results with the screen off.
  - Low-power scan mode, batched in the controller where supported
    (`reportDelayMs`), restarted every 25 minutes because Android weakens
    long-running scans.
  - **Location only when a tag is around:** fixes are requested while a tag
    was heard in the last 5 minutes and dropped otherwise, so a day with no
    tags costs no GPS.
  - `PowerPolicy` ([ADR-0019](0019-power-policy-and-still-pause.md)): in the
    saver tier the scan runs 30 s in every 3 minutes, and fixes are
    low-power and half as often. The critical tier pauses the guard.
- **Play sound through DULT only.** A separated DULT tag accepts
  `Sound_Start` from anyone on its non-owner GATT service; that is the one
  protocol meant for this. Other tags show no sound button. Requests need
  `BLUETOOTH_CONNECT`, time out, and always close the connection.
- **Ignore your own tags.** The ignore list (`KIND:ADDRESS` keys, every
  address a linked tag used) is sealed with its own Keystore key
  (`companion_trackers`), like the guard's home. Tags that change address are
  ignored only until they do.
- **Nothing leaves the device.** No address, place or alert goes to Claude or
  any server. Logs carry exception types only.
- **Permissions.** `BLUETOOTH_SCAN` is declared **without**
  `neverForLocation`: that flag makes Android drop beacon-like adverts from
  results, which would hide Find Hub tags (they share Eddystone's `0xFEAA`),
  and the watch pairs sightings with location fixes in any case. Scans
  therefore also need precise location, which the guard already asks for.
  `GuardService` adds the `connectedDevice` foreground type once a Bluetooth
  permission is granted (Android refuses the type without one).
- **Alerts** are a high-importance notification that opens **⚙ Settings ›
  Unknown trackers**, with play sound, ignore, and what to do next. They
  repeat after 6 hours if the tag is still with you.

```mermaid
flowchart LR
    Radio[BLE scan<br/>radio filters] --> Parser[TrackerAdvertParser]
    Parser -->|separated or unknown| Detector[FollowingDetector]
    Parser -->|near owner| Drop[skipped]
    Detector -->|tag heard recently| Fixes[Location fixes on]
    Fixes --> Detector
    Detector -->|3 places, 500 m, 30 min| Alert[Notification]
    Alert --> Screen[Trackers screen<br/>play sound, ignore]
    Power[PowerPolicy tier] --> Radio
    Power --> Fixes
    Guard[Security guard] -->|active| Radio
```

## Consequences

- The de-Googled R1 gets tracker alerts without Play services, under the
  same switch as the other security features.
- Detection needs movement: a tag planted on you is found once you travel,
  not while you sit at home (and auto mode pauses the guard at home).
- Tags without an owner state (SmartTag, Tile) are followed whether or not
  their owner is with you. A friend's Tile on a long walk together can
  alert; **Ignore** silences it.
- SmartTags change address often, so a lone SmartTag in a crowd of others
  may not be linked across changes and may alert late or not at all.
- Address-based ignores expire when a tag changes address (daily for most).
  That is the price of not tracking people's tags by any longer-lived ID.
- Sound requests only work for DULT tags, and only while separated.
- Unverified on the R1: controller filtering and batching on the Helio P35,
  screen-off delivery on the GSI, real duty cycle and battery cost, and the
  `Command_Response` layout on real tags.
