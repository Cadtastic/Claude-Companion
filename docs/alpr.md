# Plate-reader alerts

A short spoken warning when you approach a licence plate reader (ALPR, for
example a Flock Safety camera) that faces you (F13,
[ADR-0027](adr/0027-plate-reader-camera-alerts.md)). Cameras come from
OpenStreetMap, where volunteers map them; the launcher keeps a copy on the
device so warnings work with no signal.

## Turning it on

Plate-reader alerts are part of the [security guard](guard.md). Open
**⚙ Settings › Security guard** and set the switch to **On** or **Auto**.
In auto mode the alerts pause at home and start when you leave.

To keep the guard but turn only this feature off, set
`"features": { "alpr": false }` in `config/guard.json`, or `"enabled": false`
in `config/alpr.json`.

The guard needs precise location while in use and notifications. Nothing
else to set up: no account, no key.

## What you hear

> "Flock Safety plate reader ahead, 1000 feet, facing you."

- A camera is announced once, when it is within 400 m (about a quarter
  mile), **ahead** of you, and **facing** you.
- "Facing you" is left out when the camera's direction is not on the map.
  Those cameras are still announced, because a missing direction usually
  means nobody recorded it, not that it looks away.
- Several cameras at once make one warning: "3 plate readers ahead,
  nearest 650 feet."
- Pass the same camera again later and you hear it again.
- The warning is also a notification that clears itself after two minutes.
- Face down, the R1 stays silent (gestures, F4); the notification still
  appears.

Right after starting, before you have moved 20 m, the launcher does not know
which way you are going, so it warns about every nearby camera that faces
you.

## Map data and offline use

The first time the guard runs somewhere new, the launcher downloads the
cameras within 25 km of a point near you, from an
[Overpass API](https://wiki.openstreetmap.org/wiki/Overpass_API) server.
That copy is used offline and refreshed:

- when you come within 5 km of its edge;
- once a week, on Wi-Fi (or on mobile data with the data saver off, see
  [cellular.md](cellular.md)).

A failed download is retried after 30 minutes; the old copy stays in use.

Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright),
available under the ODbL.

## Missing or wrong cameras

Coverage is only as good as the map. If you pass a reader you were not
warned about, report it with **⚙ Settings › Report a camera**
([camera-report.md](camera-report.md)) so mappers can add it. The
[DeFlock](https://deflock.org) project maps readers in the US and explains
how to tag them.

## Privacy

- The map server is sent a circle around a point on a 5 km grid, never
  your position. Everyone in the same grid square sends the same request.
  It also sees the device's IP address, as any website does.
- Fixes and your direction of travel stay in memory only.
- The downloaded copy is sealed with its own key on the device and left out
  of backups, because its centre says roughly where you have been.
- Claude is not involved: no data about cameras or your location goes to
  the Claude API.

## Battery

The launcher asks for location more often the closer the nearest camera is:
every 3 seconds near one, up to every 2 minutes when every camera is far
away. Satellite fixes are used only within about 2 km of a camera. In the
power saver tier fixes are half as frequent; with the battery nearly empty
the guard pauses. See [battery.md](battery.md).

## Tuning

`config/alpr.json` sets the distances, angles, units and data use. See
[configuration.md](configuration.md#plate-reader-alerts).

## Known limits

- Untested on the R1 so far: location accuracy and fix rate at driving
  speed, speech delay, battery cost per hour of driving.
- Direction of travel comes from GPS fixes, so it lags a sharp turn by a
  few seconds.
- The public Overpass servers are shared and sometimes busy. A fork can set
  `overpassUrl` to a mirror or its own server.
