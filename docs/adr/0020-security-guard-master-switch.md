# ADR-0020: A security guard master switch, off at home

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

The privacy and security wave (F13 to F18, from the
[research doc](https://claude.ai/artifact/HK7C9HPems4YndaJGmWs6f)) adds
features that watch the surroundings: plate-reader camera alerts (GPS),
tracker detection (Bluetooth scanning) and more. Each one costs battery on a
3.45 Wh cell ([battery.md](../battery.md)), and most are pointless at home.
Without a shared switch, each feature would add its own on/off setting, its
own idea of "home" and its own battery rule, and the person would have to
turn six things on and off by hand.

The R1 has no NFC controller (iFixit chip ID: MT6631N covers Bluetooth and
Wi-Fi only), so an NFC tag cannot switch features on and off.

## Decision

- **One switch, three positions:** off, on, and auto (on away from home,
  paused at home). The position and the home rules are kept in
  `GuardStore`, sealed with their own Keystore key (`companion_guard`) like
  saved places (ADR-0017). Home is personal, so it never goes in `config/`.
- **Home has three kinds of rule; any one match means home.**
  - The connected Wi-Fi network's name. Free: no scanning, the system calls
    back when Wi-Fi changes.
  - A connected Bluetooth device (a home speaker, for example), from the
    system's connect and disconnect broadcasts. Also free.
  - A marked place, a circle around a local fix, checked with low-power fixes
    every `homeCheckIntervalMs` (5 minutes by default), with the same
    accuracy-aware inside and outside rule as location reminders.
  Wi-Fi and Bluetooth are checked first. Fixes are requested only while a
  place is set and the radios do not already say home. Losing home Wi-Fi or
  Bluetooth counts as leaving only after `awayGraceMs` (2 minutes), so a
  drop-out at home does not wake every feature.
- **Fail closed.** In auto mode with no home set, or before any rule has
  decided, the guard is on. A security feature that silently stays off is
  worse than a little battery.
- **Power comes from `PowerPolicy` (ADR-0019).** The critical tier pauses the
  guard (`pauseWhenCritical`, on by default); the saver tier can too
  (`pauseInSaver`, off by default). A paused guard asks for no location.
- **Features plug in.** A guarded feature implements `GuardedFeature`
  (`id`, `suspend fun run()`) and binds itself into a Hilt set.
  `GuardRuntime` runs each one while the guard is active and its switch in
  `guard.json` `features` is on, and cancels it otherwise. Features share
  one status subscription. Turning on waits 3 seconds so a status that
  flickers at start-up does not start and cancel everything; turning off is
  immediate. A feature that throws is reported and does not stop the others.
- **On-demand and safety features are not guarded.** Report a camera, photo
  redaction, the hotel check and the panic button run when asked, and the
  panic button must work whatever the switch says.
- **Runs in a foreground service** (`GuardService`, type `location`),
  started from the visible launcher like the reminder watcher, so background
  location is never requested. It runs only while the switch is on and at
  least one guarded feature is installed, and stops when the switch goes off.

```mermaid
stateDiagram-v2
    [*] --> Off
    Off --> On: switch on
    Off --> Auto: switch to auto
    state Auto {
        [*] --> Checking
        Checking --> Away: no rule matches
        Checking --> AtHome: a rule matches
        Away --> AtHome: home Wi-Fi, Bluetooth or place
        AtHome --> Away: gone for awayGraceMs, or a fix outside
    }
    On --> Paused: battery critical
    Auto --> Paused: battery critical
    Paused --> On: battery recovers (switch on)
    Paused --> Auto: battery recovers (switch auto)
    On --> Off: switch off
    Auto --> Off: switch off
```

Guarded features run in **On**, **Checking** and **Away**.

## Consequences

- One place to turn the security features on, off or automatic, and one
  definition of home for all of them. New guarded features need no settings
  screen of their own: a `features` entry in `guard.json` switches them.
- Reading the Wi-Fi name needs precise location access on Android 14, so
  auto mode needs it even for a Wi-Fi-only home.
- Android has no public "everything connected now" query for Bluetooth.
  The guard seeds from the audio profiles (A2DP, headset) and then follows
  connect broadcasts, so a non-audio home device that connected before the
  guard started is only seen at its next connect.
- One status pipeline is shared in the app scope, so the service, the
  runtime and the screen run one home detection between them.
- NFC is not supported on the R1. A fork on hardware with NFC could add a
  tag rule as a fourth `HomeRules` input.
- Until a guarded feature is installed, the switch does nothing and the
  service never starts.
- Unverified on the R1: the Wi-Fi name on the GSI with location allowed,
  ACL broadcasts on the GSI, and the cost of a fix every 5 minutes when only
  a place is set (a Wi-Fi rule avoids it).
