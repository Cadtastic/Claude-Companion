# Flashing runbook: Rabbit R1 to Android

How to take a stock Rabbit R1 to a de-Googled Android 14 GSI that runs the
Companion launcher and Claude Duet on the web, and how to go back. The
hardening steps that follow flashing are in [security.md](security.md).
Prefer pictures? See the [illustrated walkthrough](flashing-walkthrough.md).

> ⚠️ **Read before you start.** Unlocking voids the R1 warranty permanently.
> Flashing wipes the device. Rabbit's flash tool can restore stock rabbitOS,
> but take your own full backup first. You do this at your own risk.
>
> The steps below come from community reports and Rabbit's support articles
> as of December 2026. Firmware changes; check the linked sources before you
> flash, and open an issue if a step no longer matches.

## 0. What you need

- A Linux, macOS or Windows computer with Android platform-tools (`adb`,
  `fastboot`), Python 3 and [mtkclient](https://github.com/bkerler/mtkclient).
- A USB-C **data** cable.
- A GSI image: Andy Yan's LineageOS 21 `arm64` **vanilla** build, with no
  Google apps and no root (`gsi_arm64_vN` variant), from his
  [SourceForge page](https://sourceforge.net/projects/andyyan-gsi/files). Use
  the newest build and compare its checksum if one is published. Do not use the
  `gN` (Google apps) build; see [ADR-0006](adr/0006-hardened-degoogled-os.md)
  for why.

## 1. Back up the stock partitions

Do this before anything else.

```bash
# From the mtkclient folder, with the R1 powered off and connected in preloader mode
python3 mtk rl --skip userdata ./r1-stock-backup
```

Keep the backup outside this repo (the folder name is already git-ignored). It
is device-specific and should not be shared.

## 2. Unlock the bootloader

**Official route (preferred)**

1. On the R1: **Settings → r1 → Developer mode**. The device must be linked to
   your Rabbit account. Accept the warranty acknowledgement, enter the IMEI
   shown under About, and confirm.
2. **Settings → r1 → Developer → Device modification → Unlock.**
3. Use the [Rabbit R1 Flash Tool](https://rabbit-hmi-oss.github.io/flashing) to
   reboot into fastboot.
4. Run `fastboot flashing unlock`, then confirm with `fastboot getvar unlocked`.

See Rabbit's [unlock guide](https://www.rabbit.tech/support/article/unlock-bootloader-rabbit-r1).

**Community route (only if developer mode is not offered on your firmware)**

The `r1_escape` approach flips the OEM-unlock flag in the `frp` partition with
mtkclient and disables verified boot. See the
[veritas06 gist](https://gist.github.com/veritas06/462844437bd8c5751b85d99c78c68fd8)
and the [rollback gist](https://gist.github.com/taichikuji/6c0254e013b07b71eaf9ce42ae343fc2).

## 3. Flash the GSI

```bash
adb reboot bootloader
fastboot devices
fastboot -w
fastboot flash --disable-verity --disable-verification vbmeta vbmeta.img
fastboot reboot-fastboot          # userspace fastbootd, needed for the dynamic 'system' partition
fastboot flash system <gsi-filename>.img
fastboot reboot
```

- Use the **exact** filename you downloaded.
- **First boot can take about 15 minutes.** Don't reflash during that time.
- If `fastboot` hangs (USB ID `0e8d:201c`), see the `pyusb_fastboot.py`
  workaround in [frogmoses/rabbit-r1](https://github.com/frogmoses/rabbit-r1).
- To recover from a boot loop, write a known-good `boot_a` with mtkclient:
  `python3 mtk w boot_a <image>`.

## 4. Post-flash setup

```bash
adb shell wm density 180          # starting point for the 2.88" screen; try 160–200
```

Known GSI issues:

- LineageOS's Trebuchet launcher may crash-loop. Any third-party launcher
  works until the Companion launcher is installed.
- Some builds lack `AppWidgetService`, which crashes widget-heavy apps.
- If the camera stops working, community reports suggest reflashing the newest
  stock `boot.img`/`vendor.img`.

Optional: to use the R1 away from Wi-Fi, insert a nano-SIM and follow
[cellular.md](cellular.md) (mobile data, APN, what the launcher does offline).

## 5. Capture your hardware key codes

The PTT button and wheel codes are not documented and may differ between
builds. Record them and put them in your key map (see
[configuration.md](configuration.md#hardware-key-map)).

```bash
adb shell getevent -lt
# Press PTT, then scroll the wheel each way and press it.
# Note the input device and KEY_* name for each.
```

Typical input devices: `mtk-kpd`, `mtk-pmic-keys`, a scroll-wheel device and
the touchscreen. If you find codes that differ from the defaults, please open
an issue or PR so the defaults improve for everyone.

## 6. Harden the device

Work through the checklist in [security.md](security.md): passphrase, apps
from F-Droid only, radios off, private DNS. Turn USB debugging off last,
after you've captured key codes (section 5) and finished any other `adb` work.

## 7. Check Duet in the browser

1. Install **IronFox** and the **Sunup** UnifiedPush distributor from F-Droid.
   Turn on UnifiedPush in IronFox's settings.
2. Open `https://claude.ai/duet`, sign in, and allow notifications for
   `claude.ai` when asked. Duet needs an eligible plan and region.
3. Check: readable at your density, voice input works, Duet's browser view is
   usable, and a Duet notification arrives with IronFox in the background.
4. Record findings in an issue. They decide how much of the Duet pager (F5)
   is possible.

Don't install the official Claude or Duet Android apps. They need Google Play
services and are reported to refuse sign-in on devices with an unlocked
bootloader.

## Revert to stock

1. Rabbit Flash Tool → restore stock rabbitOS.
2. `fastboot flashing lock`.
3. If that fails, write back your backup: `python3 mtk wl ./r1-stock-backup`.
