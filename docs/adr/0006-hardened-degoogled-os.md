# ADR-0006: Run a hardened, de-Googled GSI

- **Status:** Accepted
- **Date:** 2026-12-18
- **Supersedes:** the "with Google apps" part of [ADR-0001](0001-android-gsi-platform.md)

## Context

The owner wants a security-focused Android in the spirit of GrapheneOS, with
no Google apps or services. Three facts shape the choice:

1. **GrapheneOS itself cannot run on the R1.** It supports Pixel phones only
   (Motorola support is planned for 2027), because it depends on hardware
   features such as a secure element and verified boot with user keys. The R1
   uses a MediaTek Helio P35, so neither GrapheneOS nor its hardening is
   available as an install.
2. **The official Claude Android apps are unlikely to sign in on any flashed
   R1.** Since about October 2026, users report that Claude app sign-in fails
   unless the device passes Play Integrity's *device* verdict, which needs a
   locked bootloader with Google-certified firmware
   ([anthropics/claude-code#105770](https://github.com/anthropics/claude-code/issues/105770)).
   A later update also gates some app features on Play Integrity, even on
   GrapheneOS with sandboxed Google Play
   ([#115087](https://github.com/anthropics/claude-code/issues/115087)). An
   unlocked R1 running a GSI fails that check with or without Google apps, so
   Google apps no longer buy us the official app. Spoofing Play Integrity is
   out of scope: it defeats a security control the service relies on.
3. **Claude Duet has a web client** at `claude.ai/duet`, so it does not need
   the Android app (see [ADR-0007](0007-duet-via-web.md)).

## Decision

- Flash a **vanilla** LineageOS 21 `arm64` GSI with no Google apps and no
  built-in root (Andy Yan's `gsi_arm64_vN` build).
- Do **not** install Google Play, Play services, GSF or microG. Get apps from
  F-Droid or as signed APKs from the developer's own release page.
- Apply the hardening baseline in [security.md](../security.md): strong
  passphrase, no root, ADB off after setup, minimal apps, private DNS,
  unused radios off.
- Keep the launcher free of Google libraries so it runs on this image
  (no Firebase, no Play services, no Google speech service).

## Consequences

- No Google account, no Play services traffic, and a much smaller app surface.
- The R1 is still **not** as secure as GrapheneOS on a Pixel. The bootloader
  stays unlocked, verified boot is off, the vendor and kernel partitions are
  stuck at Rabbit's last patch level, and the MediaTek boot ROM lets anyone
  with physical access read or write flash. [security.md](../security.md)
  spells out the threat model and what to do about it.
- Android's `SpeechRecognizer` has no default engine on a vanilla build. The
  `SpeechToText` port needs an on-device engine or a cloud engine behind the
  optional proxy (F1 open question).
- Duet push notifications need a browser that supports UnifiedPush
  (ADR-0007), since there is no Firebase Cloud Messaging.
- If Anthropic later accepts devices that fail Play Integrity, a new ADR can
  revisit the official apps. That would still need Google Play services, so it
  would trade away part of this decision.

## Alternatives considered

- **Keep the Google apps GSI (ADR-0001 as written):** the main reason for it,
  the Claude app, is reported not to sign in on unlocked devices. All the
  Google footprint, none of the benefit.
- **microG build (for example /e/OS or a microG GSI):** gives Firebase push and
  some Play APIs, but still talks to Google servers, needs signature spoofing,
  and does not pass Play Integrity's device check, so the Claude app still
  fails.
- **Port GrapheneOS:** not feasible. GrapheneOS's security model depends on
  hardware the R1 lacks, and a port would lose the properties that make it
  worth having.
- **Newer GSIs (LineageOS 22/23, Android 15/16):** may get newer security
  patches, but we have found no reports of them booting on the R1 yet.
  Revisit once someone tests one; record results in [flashing.md](../flashing.md).
