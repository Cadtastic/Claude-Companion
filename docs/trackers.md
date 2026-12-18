# Unknown trackers

Warns you when someone else's Bluetooth tracker seems to be moving with you
(F14, [ADR-0026](adr/0026-unknown-tracker-detection.md)). Android's own
tracker alerts need Google Play services, which the R1's de-Googled system
doesn't have, so the launcher does it itself.

It recognises Apple AirTags and other Find My accessories, Google Find Hub
tags, Samsung SmartTags, Tile, and any tag that follows the industry's
unwanted-tracking standard (DULT).

## Turning it on

Tracker detection is part of the [security guard](guard.md). Turn the guard
**On** or **Auto** under **⚙ Settings › Security guard** and allow nearby
devices when asked. In auto mode it pauses at home, so it watches while
you're out.

Open **⚙ Settings › Unknown trackers** to see what it is doing.

## How it decides

The R1 listens for tracker broadcasts and notes where it heard each one. A
tag is flagged when it has been with you at **3 places at least 250 m
apart, over at least 30 minutes**. A tag that stays where it is, such as a
neighbour's keys, never collects places, so it never alerts.

Tags that say their owner is nearby are skipped: they belong to someone
travelling with you. SmartTag and Tile don't say this, so a friend's Tile on
a long trip together can alert. Use **Ignore** for tags you know.

## When it alerts

You get a notification: "Unknown tracker with you". Tap it to open the
trackers screen, which shows each tag, how long it has been with you and how
close it is. Then:

- **Play sound**, where the tag allows it (tags using the DULT standard,
  while away from their owner). Listen for it.
- **Ignore**, for a tag you know. Most tags change their address daily, so
  an ignored tag may alert again on another day.
- Check bags, pockets, your coat and car. If you feel unsafe, go somewhere
  public and contact the police before removing it: the tag may be evidence.
  Removing its battery stops it reporting where you are.

**Forget ignored tags** clears the ignore list.

## Battery

- The radio itself filters for tracker broadcasts, so the R1 wakes only when
  a tag is near.
- Location is asked for only while a tag has been heard in the last 5
  minutes. No tags, no GPS.
- On low battery (saver tier) it listens 30 seconds in every 3 minutes and
  uses low-power location. When the battery is nearly empty the guard
  pauses it. See [battery.md](battery.md).

## Privacy

Nothing it hears leaves the R1: no addresses, places or alerts go to Claude
or anywhere else. The ignore list is sealed on the device with its own key.

## Permissions

- **Nearby devices** (Bluetooth scan and connect): to hear tags and to ask
  one to play its sound.
- **Precise location while in use**: Android requires it for Bluetooth scans
  that may reveal location, and the watch uses fixes to tell places apart.
  Never background location: it runs in the guard's foreground service.
- **Notifications**: for the alert.

## Tuning

`config/trackers.json` sets which tag families to watch, the scan rhythm,
and the following rule. See
[configuration.md](configuration.md#unknown-trackers). To switch tracker
detection off while keeping the guard, set `"features": { "trackers": false }`
in `config/guard.json`.

## Known limits

- It needs you to move. It won't find a tag while you stay in one place.
- A SmartTag among many others may be noticed late, because SmartTags change
  address often and the R1 only links addresses when it is sure.
- Untested on the R1 so far: screen-off scanning on the GSI, the real
  battery cost, and play sound on real tags.
