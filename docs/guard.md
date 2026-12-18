# Security guard

One switch for the launcher's battery-heavy privacy and security features
(F12, [ADR-0020](adr/0020-security-guard-master-switch.md)), with an
automatic mode that pauses them at home.

Open **⚙ Settings › Security guard**.

## The switch

| Position | What happens |
|----------|--------------|
| **Off** | Every guarded feature is off. Nothing runs in the background. |
| **On** | Guarded features run wherever you are. |
| **Auto** | Guarded features run away from home and pause at home. With no home set yet, they run everywhere. |

Whatever the switch says, a nearly empty battery pauses the guard (see
[battery.md](battery.md)). The top line of the screen and the guard's
notification say what it is doing and why.

On-demand features (report a camera, photo redaction, the hotel check) and
the panic button are not part of the switch: they work whenever you use them.

## Telling it where home is

Auto mode treats you as home when **any** of these match. Add one or more:

- **Home Wi-Fi.** Connect to your home network, then tap **Add "<name>"**.
  Costs nothing: the phone already knows which network it is on.
- **Home Bluetooth.** Connect a Bluetooth device that stays at home, such as
  a speaker, then tap **Add <device>**. Also free.
- **Home place.** Stand at home and tap **Mark here as home**. The launcher
  checks your position with a low-power fix every 5 minutes, only while
  Wi-Fi and Bluetooth don't already say you are home.

Home Wi-Fi is the best first choice. Losing it counts as leaving only after
2 minutes, so a drop-out at home does not switch the features on.

Everything you add here stays on the device, sealed with its own key. It is
never sent to Claude or written to `config/`. **Forget home…** turns the guard
off and deletes it all.

The R1 has no NFC chip, so NFC tags cannot switch the guard.

## Permissions

The guard asks for:

- **Location while in use:** for the home place, and because Android only
  reveals the Wi-Fi name to apps with location access. Never background
  location: the guard runs as a foreground service with a notification.
- **Nearby devices (Bluetooth connect):** to recognise home Bluetooth
  devices. The guard itself never scans.
- **Notifications:** for the guard's ongoing notification.

## Tuning

`config/guard.json` sets the timings, the battery rules and which guarded
features the switch covers. See
[configuration.md](configuration.md#security-guard).

## Known limits

- A home Bluetooth device that was already connected when the launcher
  started is only noticed the next time it connects.
- Untested on the R1 so far: reading the Wi-Fi name on the GSI, Bluetooth
  connect broadcasts, and the battery cost of a place-only home.
