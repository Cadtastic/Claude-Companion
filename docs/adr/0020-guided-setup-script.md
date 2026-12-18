# ADR-0020: A guided setup script in Python

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

Taking a stock R1 to a hardened companion is about forty commands across
mtkclient, fastboot and adb, in an order that matters, with three points
where a mistake erases the device or leaves it unbootable
([flashing.md](../flashing.md), [security.md](../security.md),
[battery.md](../battery.md)). Forkers run it on Windows, macOS and Linux.
Some steps cannot be automated at all: Rabbit's developer mode is a setting
on the device, the Flash Tool is a web page, and a fresh Android asks a
person to allow USB debugging.

## Decision

- **One tool, `scripts/r1-setup`, written in Python with the standard
  library only.** Python 3.10+ is already required by mtkclient, so it adds
  no dependency. `r1-setup.ps1` and `r1-setup.sh` only locate Python and
  start the package, so all three platforms run the same logic.
- **Phases behind ports.** Each phase (`preflight`, `downloads`, `backup`,
  `unlock`, `flash`, `firstboot`, `harden`, `apps`, `keycodes`, `finish`)
  depends on four interfaces: command runner, console, downloader, state
  store. Dry run is a runner that prints instead of executing, so there is
  no "if dry run" around individual commands that could be forgotten.
- **Resumable by state and by inspection.** Finished phases are recorded in
  `state.json`; each phase also checks the device (backup present,
  bootloader unlocked, setting already correct) so repeating one is safe.
- **Destructive steps need a typed word** (`UNLOCK`, `WIPE`, `FLASH`). No
  flag bypasses it, and a missing terminal is an error.
- **Files are verified before use.** A digest in the configuration is
  authoritative. Without one, the person compares the printed digest with
  the publisher's page and types `matches`; that digest is then remembered
  and enforced. mtkclient is checked out at a pinned commit.
- **Guided, not unattended.** Manual steps are pauses with instructions.
  The community unlock route, the lock-screen passphrase and all secrets
  stay manual.
- **Configuration in `setup.json`**, with `setup.local.json` (git-ignored)
  and `--config` overrides, following [configuration.md](../configuration.md).
  It lives beside the script, not in `config/`, because `config/*.json` is
  packaged into the launcher APK.

## Consequences

- One code base to test; CI runs unit tests and a dry run on three
  operating systems.
- The work folder (`~/r1-setup` by default) holds the device backup and
  must stay out of git and out of shared folders.
- Unpinned digests rely on the person comparing them. Pinning them in
  `setup.json` needs a maintainer to refresh them when publishers release.
- The device commands are unverified until someone runs the script on an
  R1; `settings` keys may not stick on every GSI build, so the script reads
  each one back and reports the ones that did not.
- mtkclient's Python requirements are installed unpinned from PyPI into a
  private virtual environment.

## Alternatives considered

- **PowerShell and bash scripts with the same steps.** Two implementations
  of flashing logic drift apart, and neither is easy to unit test. Rejected.
- **A fully unattended script.** Not possible (developer mode, Flash Tool,
  USB debugging prompt) and unsafe for the wipe. Rejected.
- **Pinning every digest now.** The publishers' sites could not be fetched
  when this was written, and guessing a digest is worse than asking.
  Deferred.
- **Setting the passphrase with `locksettings`.** The passphrase would
  appear in the process list and the log. Rejected.
