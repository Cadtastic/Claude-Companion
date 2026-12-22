# Security and privacy hardening

How the R1 is set up to be as close to a GrapheneOS-style, de-Googled device
as its hardware allows, and where it falls short. The decision behind this is
[ADR-0006](adr/0006-hardened-degoogled-os.md).

## What you get, and what you don't

GrapheneOS only supports Pixel phones, so it cannot be installed on the R1.
This setup copies its spirit (no Google, minimal apps, no root, locked-down
defaults), but the R1's MediaTek hardware sets hard limits.

| Property | GrapheneOS on a Pixel | This setup on an R1 |
|----------|-----------------------|---------------------|
| No Google apps or services by default | Yes | Yes (vanilla GSI, no microG) |
| Verified boot with a locked bootloader | Yes, with GrapheneOS keys | **No.** Bootloader stays unlocked and verified boot is disabled |
| Hardware secure element for passcode limits | Yes (Titan M2) | **No** |
| Firmware, kernel and vendor security patches | Monthly | **System only.** Vendor, kernel and firmware stay at Rabbit's last release |
| Hardened memory allocator, exploit mitigations | Yes | Standard LineageOS |
| Protection against someone holding the device | Strong | **Weak.** The MediaTek boot ROM lets anyone with USB access read and write flash |
| Per-app network permission | Yes | Yes (LineageOS: app info → Mobile data and Wi-Fi → Network access) |
| Sandboxed Google Play option | Yes | Not used |

**Bottom line:** treat the R1 as a low-trust accessory. Keep high-value data
off it, protect your Claude account and API key, and assume someone who steals
it and has time can get at what's on it.

## Threat model

| Threat | Risk on the R1 | Main defenses |
|--------|----------------|---------------|
| Remote attack through a browser page or app | Medium | Few apps, hardened browser, current system patches |
| Tracking and data collection by Google | Low | No Google apps, services or account |
| A lost or stolen device | High | Strong passphrase, revocable API key, nothing valuable stored locally |
| Tampering while you're not looking | High | Keep it with you; reflash if in doubt |
| A malicious or modified system image | Medium | Download only from the builder's official page, check checksums when published |

## Hardening checklist

Do these after [flashing](flashing.md). Each one is optional, but the defaults
in this repo assume all of them. The [setup script](setup-script.md) applies the
ones `adb` can set (scanning, screen timeout, private DNS, Bluetooth, USB
debugging) and lists the rest for you to do by hand.

### Image and apps

- [ ] Use the **vanilla** build with no root (`gsi_arm64_vN`). Do not add
      Google apps, microG or Magisk.
- [ ] Download only from the builder's official download page, and compare
      the SHA-256 checksum when one is published.
- [ ] Install apps only from F-Droid or as signed APKs from the developer's own
      release page. Keep the list short: launcher, browser, UnifiedPush
      distributor, a text-to-speech engine (RHVoice or eSpeak NG), and
      anything a feature actually needs.
- [ ] Disable bundled apps you don't use:
      `adb shell pm disable-user --user 0 <package>`. Undo with
      `adb shell pm enable <package>`.

### Lock screen and data

- [ ] Set a long **alphanumeric passphrase**, not a PIN. Without a secure
      element, the passphrase is the main protection for your data at rest.
- [ ] Set a short screen timeout (30 s fits a handheld).
- [ ] If your build offers it (LineageOS **Trust** settings), restrict USB
      while the screen is locked.

### Debugging and radios

- [ ] When setup is done, turn USB debugging off: **Settings → System →
      Developer options → USB debugging**. Turn it back on only when you need
      `adb`.
- [ ] Turn off Wi-Fi and Bluetooth scanning: **Settings → Location → Location
      services**.
- [ ] Turn Bluetooth and location off unless a feature needs them (F11 needs
      location).
- [ ] Remove the SIM if you don't use mobile data (F7).

### Network

- [ ] Set **Private DNS** to an encrypted DNS provider you trust:
      **Settings → Network and internet → Private DNS**.
- [ ] Deny network access to any app that doesn't need it (app info →
      **Mobile data and Wi-Fi → Network access**).

- [ ] On mobile data, keep `network.outbox.queueLook` on only if you want
      photos taken offline kept until they can be sent. They are encrypted
      with their own Keystore key, capped at 5 and dropped after 48 hours;
      **⚙ Settings › Clear history** empties the queue
      ([ADR-0018](adr/0018-cellular-data-saver-and-offline-queue.md)).

### Browser for Duet

- [ ] Install **IronFox** and a UnifiedPush distributor (Sunup is the one
      reported to work) from F-Droid. Turn on UnifiedPush in IronFox's
      settings, then allow notifications for `claude.ai` only. Some users
      report notifications arriving only after IronFox is opened, so check
      background delivery during the M1 test.
      See [ADR-0007](adr/0007-duet-via-web.md).

### Conversation history

- [ ] Keep `config/history.json` at its short defaults (7 days, no images), or
      set `"persist": false` if you don't need history after a restart. See
      [configuration.md](configuration.md#history).
- History is encrypted per message with a Keystore key that never leaves the
  device, so a copied database or flash dump of the file is unreadable on
  its own. Someone who can run code on your unlocked R1 can still read it;
  short retention limits what they get ([ADR-0011](adr/0011-encrypted-conversation-history.md)).

### Voice capture

- [ ] Leave `includeTranscript` off unless your webhook needs it, so only the
      organised items leave the device. Use an `https://` webhook you control
      and a token where the service supports one. See
      [configuration.md](configuration.md#voice-capture).
- The on-device capture list and the webhook and email settings are encrypted
  with their own Keystore keys and are not in backups. **Clear all** on the
  capture screen deletes the list and its key
  ([ADR-0013](adr/0013-voice-capture-and-sinks.md)).

### Location reminders

- [ ] Grant location **while using the app** only; the watcher never needs
      background location. Turn location off when no reminder is waiting if
      you prefer. See [reminders.md](reminders.md#privacy).
- Places, reminders and presence are sealed with their own Keystore key and
  are not in backups. Claude sees place names, never coordinates, and no
  geocoding service is used ([ADR-0017](adr/0017-location-reminders.md)).

### Plate-reader alerts

- The map server gets a circle around a point on a 5 km grid, never your
  position, plus the device's IP address. The downloaded copy is sealed with
  its own key and not in backups. Claude is not involved. See
  [alpr.md](alpr.md#privacy) and
  [ADR-0027](adr/0027-plate-reader-camera-alerts.md).

### Report a camera

- A posted note is public and shows that someone stood there at that time.
  Nothing is posted without your confirmation of the exact text. See
  [camera-report.md](camera-report.md#privacy).
- Claude sees the photo but not the location; OpenStreetMap gets an area
  around you when you move to post, then the point and text on confirm, and
  the device's IP address, but not the photo. Notes
  are anonymous, and nothing is kept on the device
  ([ADR-0021](adr/0021-report-a-camera-to-openstreetmap.md)).

### Photo privacy guard

- Look photos have faces and plates covered on the device before they are
  sent, queued or saved. Leave `redactPhotos` on unless you need Claude to
  read a plate. Detection misses some faces, and plates unlike the model's
  Chinese training set (US plates are unverified); frame photos with that
  in mind ([privacy.md](privacy.md#limits)).
- [ ] Mark places where the camera must stay off under **Settings › Privacy
      guard**. Set `whenLocationUnknown` to `block` if a missed fix must not
      mean a photo.
- The detection models are pinned by SHA-256; a fork that changes them must
  change the hash too ([ADR-0022](adr/0022-photo-privacy-guard.md)).

### Your tools

- [ ] Give each tool server a token of its own, with the least access your
      server allows, so the R1 can be revoked on its own. Tokens are sealed
      with their own Keystore key and never leave the device except to that
      server ([tools.md](tools.md#privacy-and-safety)).
- [ ] Keep anything that changes state on **Ask**. Use **Auto** only for
      read-only tools, and the **Claude API** route only for public servers
      whose enabled tools are all safe to run unasked
      ([ADR-0016](adr/0016-your-own-tools-via-mcp.md)).
- Tool results go to Claude as part of the conversation. Claude is told not
  to follow instructions inside them, and every Ask tool still needs your
  press, so an injected instruction cannot act on its own.

### Dock calendar

- [ ] Use an app-specific password for CalDAV, or a private iCal link you can
      reset, so the R1's access can be revoked on its own. Both are stored
      sealed with a Keystore key on the device ([dock.md](dock.md#privacy)).
- [ ] Decide what the dock's brief may tell Claude: set
      `brief.shareEventDetails` and `brief.shareDuetDetails` to `false` to send
      only times and counts ([configuration.md](configuration.md#dock)).

### Dev pager

- [ ] Use a fine-grained GitHub token limited to the watched repositories,
      read-only, with a short expiry. Revoke it on GitHub if the R1 is lost
      ([dev-pager.md](dev-pager.md#set-it-up)).
- [ ] Decide whether Claude may see CI logs: `ask.includeLogTail: false`
      sends only check names, summaries and annotations
      ([configuration.md](configuration.md#dev-pager)).
- The token is sealed with its own Keystore key and excluded from backups.
  It is only sent to the configured API host; redirects to log storage go
  without it ([ADR-0015](adr/0015-dev-pager-and-code-host.md)).

### Claude credentials

- [ ] The API key is optional. If you use one, dedicate it to this device, in
      its own Anthropic Console workspace with a monthly spend limit. Revoke it in the Console if the R1
      is lost. The launcher stores it with the Android Keystore
      ([ARD](ard.md#7-cross-cutting-concerns)).
- [ ] Protect the email or single sign-on account you use to sign in to
      Claude with two-step verification, since it controls the browser
      session on the R1.

### Updates

- [ ] Check the builder's download page monthly. To update, flash only the
      new `system` image (section 3 of [flashing.md](flashing.md) without
      `fastboot -w`), which keeps your data. Back up anything important first.
      Only do this within the same LineageOS version; moving to a new major
      version needs a wipe.
- [ ] Note the Android security patch level after each update
      (**Settings → About → Android version**). Vendor and kernel patches will
      not change.

## If the device is lost or stolen

1. Revoke the R1's API key in the Anthropic Console.
2. Sign the R1 out of your Claude account from your account settings on
   another device, if your settings offer it.
3. Revoke any tokens the optional proxy (F10) issued to the device.
