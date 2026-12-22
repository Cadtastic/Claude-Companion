# Setup script

`scripts/r1-setup` runs the whole [flashing runbook](flashing.md) and the
parts of the [hardening](security.md) and [battery](battery.md) checklists
that a computer can do: tool checks, verified downloads, the stock backup,
the bootloader unlock, the flash, first-boot settings and app installs. It
stops and tells you what to do wherever a person is needed. The decisions
behind it are in [ADR-0025](adr/0025-guided-setup-script.md).

> ⚠️ **Not yet run against a real R1.** The logic is covered by unit tests and
> dry runs on Windows, macOS and Linux, but the device commands come from the
> runbook and have not been confirmed end to end. Read the dry run first, keep
> the runbook open, and please report what differs on your device.
>
> Unlocking voids the R1's warranty and flashing erases it. You do this at
> your own risk.

## What it does

```mermaid
flowchart TD
    P[preflight<br/>tools, mtkclient] --> D[downloads<br/>image and apps, verified]
    D --> B[backup<br/>stock partitions]
    B --> U[unlock<br/>type UNLOCK]
    U --> F[flash<br/>type WIPE]
    F --> FB[firstboot<br/>wait, density]
    FB --> H[harden<br/>security and battery settings]
    H --> A[apps<br/>F-Droid, IronFox, launcher]
    A --> K[keycodes<br/>PTT and wheel]
    K --> X[finish<br/>manual steps, wireless debugging off]
```

| Phase | Automatic | You do |
|-------|-----------|--------|
| `preflight` | Checks `adb`, `fastboot`, `git`; clones mtkclient at a pinned commit into its own virtual environment | Install anything missing; on Windows, the three USB drivers |
| `downloads` | Downloads the system image and apps, checks their checksums, unpacks the image | Compare a checksum with the publisher's page when none is pinned; download files that have no direct address |
| `backup` | Reads every partition except `userdata` with mtkclient; checks `vbmeta_a.bin` and `boot_a.bin` exist; writes a SHA-256 manifest | Power the R1 off and plug it in when asked |
| `unlock` | Shows which device is in fastboot mode, `fastboot flashing unlock`, then checks `unlocked: yes` | Turn on developer mode + bootloader unlock in the OS3 web portal (not the device); enter fastboot; check the device shown and type `UNLOCK`; confirm on the R1 if it asks |
| `flash` | Re-checks the image and `vbmeta`, shows the device, `fastboot -w`, flashes `vbmeta` with verification disabled, switches to fastbootd, flashes `system`, reboots | Check the device shown and type `WIPE` |
| `firstboot` | Waits for Android, sets the screen density | Turn on **wireless** debugging and pair the computer (adb over USB doesn't work on the R1); confirm the device adb shows is your R1 |
| `harden` | Applies the settings in `hardening.settings`, private DNS, Bluetooth off, disables listed packages | Give a private DNS host name, or skip |
| `apps` | Installs the verified APKs and the launcher, makes the launcher the home screen | Install Sunup and a text-to-speech engine from F-Droid; sign in to Duet in IronFox |
| `keycodes` | Records 20 seconds of `getevent -lt` to `keycodes.txt` | Press the button and the wheel |
| `finish` | Turns wireless debugging off if you agree | Set a passphrase, enter an API key or skip it, the rest of the checklist |

It never does these, by design: the community unlock route, setting your
lock-screen passphrase (it would pass through the command line), entering
any key or account, and re-locking the bootloader.

## Run it

You need Python 3.10 or newer (mtkclient needs it anyway), Git and Android
platform-tools; see section 0 of the [runbook](flashing.md).

**Windows (PowerShell):**

```powershell
cd scripts\r1-setup
.\r1-setup.ps1 --dry-run     # prints every command and prompt, changes nothing
.\r1-setup.ps1               # the real run
```

If PowerShell refuses to run the script, start it for this window only with
`powershell -ExecutionPolicy Bypass -File .\r1-setup.ps1 --dry-run`.

**macOS and Linux:**

```bash
cd scripts/r1-setup
./r1-setup.sh --dry-run
./r1-setup.sh
```

Both launchers only find Python and start the same `r1setup` package.

### Options

| Option | Effect |
|--------|--------|
| `--dry-run` | Print every command and prompt. Nothing is downloaded, run or written. |
| `--list` | Show the phases and which have finished. |
| `--workdir DIR` | Where downloads, tools, the backup, the log and the state go. Default `~/r1-setup`. Keep it outside any git repository. |
| `--from PHASE` | Start at this phase and continue to the end. |
| `--only PHASE` | Run only this phase. Repeatable. |
| `--redo PHASE` | Forget that a phase finished so it runs again. Repeatable. |
| `--launcher-apk APK` | The Companion launcher APK to install (the `companion-debug-apk` CI artifact, or your own build). |
| `--keep-data` | With `flash`: write only the system image, no wipe. For monthly updates within the same LineageOS version. |
| `--config FILE` | Extra JSON merged over `setup.json`. Repeatable. |

## Stopping and resuming

Every finished phase is recorded in `state.json` in the work folder. If a
phase fails, or you press Ctrl+C, run the same command again: finished phases
are skipped and the interrupted one starts over. Each phase checks the
device before acting, so repeating one is safe: an existing backup is not
read again, an unlocked bootloader is left alone, a setting that already has
the right value is not written, and a partial download continues.

A full wipe marks `firstboot`, `harden`, `apps`, `keycodes` and `finish` as
not done, because the wipe undid them. This is recorded just before the
wipe, so it holds even if the flash then fails part-way.

Monthly update, keeping your data (after putting the new image's address
and file name in `setup.local.json`):

```bash
./r1-setup.sh --only downloads --only flash --redo downloads --redo flash --keep-data
```

Everything printed, and what you answered, is also written to
`r1-setup.log` in the work folder. It can contain your device's serial
number, so read it before sharing.

## Safety rules

- **Nothing is erased without a typed word.** `unlock` needs `UNLOCK` and
  `flash` needs `WIPE` (`FLASH` with `--keep-data`). `y` or Enter is not
  enough, and no option skips it. With no terminal attached the script stops.
- **You see the device before it is changed.** The typed prompt shows the
  product name and serial number that the device in fastboot mode reports,
  and says so if the serial differs from the one this work folder was used
  with before. Every fastboot command after that is pinned to that serial
  (`-s`). If the device that comes back after the switch to fastbootd
  reports a different serial or product, nothing more is sent until you have
  seen it and typed the word again. The
  first time adb reaches a device, the script shows its model and serial and
  asks whether it is your R1 before it reboots it or changes a setting; the
  answer is remembered per serial and model, and asked again after a wipe.
  Nobody has recorded the R1's fastboot product name yet. Once you know it,
  set `device.fastbootProducts` and any other product is refused outright.
- **One device only.** If `adb` or `fastboot` lists more than one device, the
  script stops, even when two devices report the same serial number (many
  MediaTek devices share a placeholder). Unplug other phones anyway.
- **No unlock or flash without a sound backup.** Both refuse to run until
  the backup has `boot_a.bin` and a `vbmeta_a.bin` that starts with the
  verified-boot header. `vbmeta_a.bin` is compared with the backup's
  checksum manifest again immediately before it is flashed. This also
  applies with `--keep-data`: the backup is the way back if an update does
  not boot.
- **Verified files only.** See below. The system image and each downloaded
  APK are hashed again immediately before use. The launcher APK is the one
  exception: a path you pass is trusted as your own build or CI download.
  Its SHA-256 is printed and recorded, and a later run refuses to reuse the
  path if the file changed.
- **HTTPS only.** A redirect to a non-HTTPS address is refused before any
  request is sent there.

## Checksums

| Situation | What happens |
|-----------|--------------|
| `sha256`, `sha1` or `signingCertSha256` is set in the configuration | Each one that is set must match, or the file is renamed to `<name>.rejected` and the run stops. |
| None is set | The script prints the file's SHA-256 and SHA-1, and for an APK the SHA-256 fingerprint of its signing certificate, with the publisher's page. You compare and type `matches`. The accepted SHA-256 is remembered in `state.json`. |
| A file differs from the one you accepted before | The prompt says so and you must compare and type `matches` again. Expected after a publisher's update; suspicious otherwise. |

What to compare depends on the publisher. SourceForge shows a file SHA-1
for the system image. App publishers usually publish the fingerprint of
their signing certificate instead of a file checksum (F-Droid lists its
keys in its documentation; IronFox shows its fingerprint on its download
page), so for APKs compare the signing certificate line.

`signingCertSha256` survives app updates, so it is the better value to pin
for an APK. The script reads the certificate from the APK's v2/v3 signature
block, applying the same structural checks Android uses to decide whether
that block counts, and requires every signature scheme in the file to name
the same single certificate. A v3.1 signature on its own does not count,
because Android can skip it. It does not check the signature itself:
Android does that when the APK is installed and refuses a file whose
signature does not match its certificate. An app whose signing key was
rotated shows "not established"; pin its `sha256` instead.

The shipped `setup.json` pins no checksums or fingerprints, because the
maintainers could not reach the publishers' pages to confirm them when
this was written. mtkclient is pinned to a commit. If you verify a value,
please open a PR that adds it.

## Configuration

`scripts/r1-setup/setup.json` holds the defaults. Put your own values in
`scripts/r1-setup/setup.local.json` (ignored by git) or pass `--config`.
Objects merge key by key; lists are replaced whole.

```json
{
  "device": { "density": 170 },
  "hardening": {
    "privateDnsHostname": "dns.example.net",
    "disablePackages": ["org.lineageos.recorder"]
  }
}
```

| Key | Meaning |
|-----|---------|
| `device.density` | Screen density for `wm density`. Try 160 to 200. |
| `device.bootTimeoutMinutes` | How long to wait for the first boot and for adb. |
| `device.fastbootProducts[]` | Product names (`fastboot getvar product`) the script may unlock or flash. Empty means any, after you confirm the device shown. |
| `mtkclient.repo`, `mtkclient.ref` | Where mtkclient comes from, and the commit or tag to check out. |
| `gsi` | The system image: `url`, `fileName`, `unpack` (`gz` or `none`), `sha256`, `sha1`, `sourcePage`. |
| `apps[]` | APKs to install, same fields as `gsi` plus `signingCertSha256` (colons and capitals are accepted). An empty `url` means "I will download it myself": the script waits for the file in the downloads folder, then verifies it. |
| `launcher.package` | The launcher's application id, if you built it with your own. |
| `launcher.apk` | Path to the launcher APK, instead of `--launcher-apk`. |
| `hardening.settings[]` | `namespace` (`global`, `secure`, `system`), `key`, `value`, `why`. Applied with `settings put` and read back. |
| `hardening.privateDnsHostname` | Private DNS host. Empty means the script asks. |
| `hardening.bluetooth` | `off` or `leave`. |
| `hardening.disablePackages[]` | Packages to disable for the main user. Check what each does first; `adb shell pm enable <package>` undoes it. |

Values sent to the device are restricted to plain tokens, so a
configuration file cannot smuggle a shell command into `adb shell`.

## Develop and test

The package uses only the Python standard library.

```bash
cd scripts/r1-setup
python -m unittest discover -s tests -t .
```

Phases depend on small interfaces (`ports.py`): a command runner, a console,
a downloader and a state store. The real ones are in `adapters.py`; tests
swap in fakes, so every guard above is tested without a device. To add a
phase, write a class with `name`, `title` and `run(ctx)` under `phases/` and
add it to `all_phases()`. CI runs the tests and a dry run through each
launcher on Windows, macOS and Linux.
