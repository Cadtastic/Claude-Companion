# Flashing runbook: Rabbit R1 to Android

How to take a stock Rabbit R1 to a de-Googled Android 14 GSI that runs the
Companion launcher and Claude Duet on the web, and how to go back. The
hardening steps that follow flashing are in [security.md](security.md).
Prefer an interactive version? The [illustrated walkthrough](https://claude.ai/artifact/LBBNWCQ6U1ZJv3Dwkvfq7N)
has the same steps with drawings, per-OS install instructions, copy buttons
and a progress checklist.

Prefer to have the commands run for you? The [setup script](setup-script.md)
walks through this runbook and the hardening steps, pausing wherever you are
needed. Start with its `--dry-run`.

> ⚠️ **Read before you start.** Unlocking voids the R1 warranty permanently.
> Flashing wipes the device. Rabbit's flash tool can restore stock rabbitOS,
> but take your own full backup first. You do this at your own risk.
>
> The steps below come from community reports and Rabbit's support articles
> as of December 2026. Firmware changes; check the linked sources before you
> flash, and open an issue if a step no longer matches.

## 0. What you need

```mermaid
flowchart LR
    A[Gather tools] --> B[Back up] --> C[Dev mode + bootloader unlock<br/>in OS3 web portal]
    C --> C2{get_unlock_ability<br/>non-zero?}
    C2 -- yes --> D[Official unlock]
    C2 -- no --> E[Community unlock<br/>frp flag via mtkclient]
    D --> F[Flash vbmeta + GSI] --> G[Wireless adb + density + launcher] --> H[Key codes] --> I[Apps] --> J[Harden] --> K[Duet check]
    E --> D
```

Also have ready: a USB-C **data** cable (charge-only cables don't show up in
`adb devices`), the R1 charged above 50% and linked to your Rabbit account,
and its IMEI from **Settings → About**. Versions below are as of December 2026.

### On the computer

| Tool | Where | Get | Check |
|------|-------|-----|-------|
| Android platform-tools | [developer.android.com](https://developer.android.com/tools/releases/platform-tools) | `platform-tools-latest-windows.zip` (37.0.3). Unzip to `C:\platform-tools` and add it to `Path`. macOS: `brew install --cask android-platform-tools`. Linux: your distro's platform-tools package or the Linux zip. | `adb version`, `fastboot --version` |
| Google USB Driver (Windows only) | [developer.android.com](https://developer.android.com/studio/run/win-usb) | `usb_driver` zip. If the R1 shows a yellow warning in Device Manager: Update driver → Browse → the unzipped folder → *Android ADB Interface* (or *Android Bootloader Interface* in fastboot). | `adb devices`, `fastboot devices` list the R1 |
| MediaTek Preloader USB VCOM driver (Windows only) | [rabbit-hmi-oss/firmware releases](https://github.com/rabbit-hmi-oss/firmware/releases), tag `drivers` | Install the `.inf` before using the Flash Tool or mtkclient. | *MediaTek PreLoader USB VCOM* appears under Ports when you plug in the powered-off R1 |
| Python 3.10+ | [python.org](https://www.python.org/downloads/) | Windows installer, with **Add python.exe to PATH** ticked. macOS: `brew install python@3.13`. Linux: `python3 python3-pip python3-venv`. | `python --version` |
| Git | [git-scm.com](https://git-scm.com/downloads) | Git for Windows with defaults. macOS: `xcode-select --install`. | `git --version` |
| UsbDk (Windows only) | [daynix/UsbDk releases](https://github.com/daynix/UsbDk/releases) | The x64 `.msi` from the latest release (v1.00-22). | `UsbDkController -n` shows `0x0E8D 0x0003` with the R1 in preloader |
| mtkclient | [bkerler/mtkclient](https://github.com/bkerler/mtkclient) | `git clone https://github.com/bkerler/mtkclient`, `cd mtkclient`, `pip install -r requirements.txt`. Windows: optional [WinFsp](https://winfsp.dev/rel/); Visual Studio Build Tools if a wheel fails. Linux: copy `Setup/Linux/*.rules` to `/etc/udev/rules.d/` and join `plugdev`/`dialout`. macOS: `brew install macfuse openssl libusb` first. | `python mtk.py --help` |
| Rabbit R1 Flash Tool | [rabbit-hmi-oss.github.io/flashing](https://rabbit-hmi-oss.github.io/flashing) | A web page; open it in Chrome or Edge. | It shows *Enter Fastboot Mode* |
| Stock rabbitOS zip (for reverting) | [rabbit-hmi-oss/firmware releases](https://github.com/rabbit-hmi-oss/firmware/releases) | Newest rabbitOS zip, unzipped. | Folder of image files |
| LineageOS 21 GSI | [Andy Yan on SourceForge](https://sourceforge.net/projects/andyyan-gsi/files) | Newest `lineage-21.0-YYYYMMDD-UNOFFICIAL-gsi_arm64_vN.img.gz` (vanilla: no Google apps, no root; newest seen 20261108 in `lineage-21-pre-qpr2-light`, about 1.4 GB). Not the `gN` build; see [ADR-0006](adr/0006-hardened-degoogled-os.md). Unpack to `.img` with [7-Zip](https://www.7-zip.org/) or `gunzip`. | SHA1 matches SourceForge's file info: `certutil -hashfile <file> SHA1` / `shasum -a 1 <file>` |

### For the R1 (installed after flashing)

| App | Where | Get |
|-----|-------|-----|
| F-Droid | [f-droid.org](https://f-droid.org/) | `F-Droid.apk` (or F-Droid Basic) → `adb install F-Droid.apk` |
| IronFox | [ironfoxoss.org/download](https://ironfoxoss.org/download/) | `ironfox-<version>-arm64-v8a.apk`, or the F-Droid repo `https://fdroid.ironfoxoss.org/fdroid/repo`. Check the package is `org.ironfoxoss.ironfox` and the signing-certificate hash matches the download page. |
| Sunup | [F-Droid](https://f-droid.org/packages/org.unifiedpush.distributor.sunup/) | UnifiedPush distributor for IronFox |
| Text-to-speech | [RHVoice](https://f-droid.org/packages/com.github.olga_yakovleva.rhvoice.android/) or [eSpeak NG](https://f-droid.org/packages/com.reecedunn.espeak/) | Pick one, download a voice, set it as the preferred engine |
| Companion launcher | [CI runs](https://github.com/Cadtastic/Claude-Companion/actions) | `companion-debug-apk` artifact from the newest green run on `main` (needs a GitHub sign-in, kept 14 days), or build it ([development.md](development.md)). `adb install -r app-debug.apk` |

## 1. Back up the stock partitions

Do this before anything else.

```bash
# From the mtkclient folder, with the R1 powered off and connected in preloader mode
python mtk.py rl --skip userdata r1-stock-backup
```

Keep the backup outside this repo (the folder name is already git-ignored). It
is device-specific and should not be shared. Its `vbmeta_a.bin` is the
image you flash as `vbmeta` in section 3.

## 2. Unlock the bootloader

**Turn on developer mode (web portal, not the device)**

Developer mode is **not** in the R1's on-device settings. It lives in Rabbit's
OS3 web portal:

1. Sign in at [os3.rabbit.tech](https://os3.rabbit.tech) and open
   **settings → r1**. The option appears only once the R1 is linked to your
   account.
2. In the **developer mode** section, accept the warranty acknowledgement
   (type the exact sentence it asks for), enter the IMEI shown under the R1's
   **Settings → About**, and enable it. This permanently voids the warranty.
3. Turn on the **bootloader unlock** toggle. Leave the R1 powered on and
   online so the setting can sync to the device.

See Rabbit's [unlock guide](https://www.rabbit.tech/support/article/unlock-bootloader-rabbit-r1).

**Enter fastboot**

The [Rabbit R1 Flash Tool](https://rabbit-hmi-oss.github.io/flashing)'s
**Enter Fastboot Mode** talks to the powered-off R1's preloader over Web
Serial (USB ID `0e8d:2000`). On Windows this needs the **MediaTek Preloader
USB VCOM** driver installed first, or the browser sees no serial port and the
button does nothing. Click **Enter Fastboot Mode**, then plug in the
powered-off R1; the preloader stays up for several seconds, not the ~1.5 s
older notes claim.

If the Flash Tool is unreliable, driving the preloader directly is steadier:
`python mtk.py meta FASTBOOT` from the mtkclient folder (power the R1 off,
start the command, then plug in) switches it to fastboot. A tiny pyserial
script that opens the `0e8d:2000` COM port and writes `FASTBOOT` (the
preloader replies `READYTOOBTSAF`) does the same thing.

**Unlock**

```bash
fastboot devices
fastboot flashing get_unlock_ability   # must be non-zero before unlocking
fastboot flashing unlock               # confirm on the R1 if it asks
fastboot getvar unlocked               # expect: unlocked: yes
```

If `get_unlock_ability` is `0`, the OS3 toggle has not reached the device.
Keep the R1 on and online for a few minutes, toggle bootloader unlock off and
on again, and retry. In practice the web toggle can stay unsynced even after a
long wait; if so, use the community route below.

**Community route (if `get_unlock_ability` stays 0)**

The `r1_escape` approach flips the OEM-unlock-allowed flag in the `frp`
partition with mtkclient, which makes `fastboot flashing unlock` succeed. In
short: read `frp`, set the unlock flag, write `frp` back, then unlock. Keep
the original `frp` from your backup so you can restore it. See the
[veritas06 gist](https://gist.github.com/veritas06/462844437bd8c5751b85d99c78c68fd8)
and the [rollback gist](https://gist.github.com/taichikuji/6c0254e013b07b71eaf9ce42ae343fc2).

> **Windows + mtkclient gotcha.** mtkclient reaches the device through the
> UsbDk backend. Recent Windows builds need a **reboot after installing
> UsbDk** before it binds the preloader, and some mtkclient versions disable
> the UsbDk backend on those builds (a commented-out `libusb_set_option(ctx,
> 1)` in `Library/Connection/usblib.py`) — re-enabling it restores DA access.
> With UsbDk working, mtkclient reads and writes partitions over the preloader
> at ~16 MB/s. Use a direct USB port, not a hub.

## 3. Flash the GSI

```mermaid
stateDiagram-v2
    direction LR
    rabbitOS: rabbitOS (stock)
    bootloader: fastboot (bootloader)
    fastbootd: fastbootd (userspace)
    android: LineageOS GSI
    rabbitOS --> bootloader: adb reboot bootloader
    bootloader --> fastbootd: fastboot reboot-fastboot
    fastbootd --> android: flash system, reboot
```

```bash
adb reboot bootloader
fastboot devices
fastboot -w
fastboot flash --disable-verity --disable-verification vbmeta r1-stock-backup/vbmeta_a.bin
fastboot reboot-fastboot          # userspace fastbootd, needed for the dynamic 'system' partition
fastboot flash system <gsi-filename>.img
fastboot reboot
```

- Use the **exact** filename you downloaded.
- **First boot can take about 15 minutes.** Don't reflash during that time.
- **fastbootd needs its own Windows driver.** After `reboot-fastboot` the R1
  re-enumerates under Google's USB ID `18d1:4ee0` (named *r1*) and shows a
  yellow warning. Bind the Google USB Driver to it the same way as the
  bootloader (Device Manager → Update driver → Browse → the `usb_driver`
  folder → *Android Bootloader Interface*), then `fastboot devices` lists it
  again. `fastboot -s <serial> getvar is-userspace` returns `yes` in fastbootd.
- The `vbmeta` flash prints a benign `Fetching super ... unknown command` /
  `Failed to fetch ... super partition` line, then writes `vbmeta_a` fine.
- If `fastboot` hangs (USB ID `0e8d:201c`), see the `pyusb_fastboot.py`
  workaround in [frogmoses/rabbit-r1](https://github.com/frogmoses/rabbit-r1).
- If `fastboot flash system` fails with *Not enough space to resize
  partition*, the GSI is larger than the stock system. AOSP's GSI
  instructions free space with `fastboot delete-logical-partition product_a`
  (run in fastbootd), then flash `system` again. This has not been confirmed
  on an R1; your backup holds the original `super` partition.
- To recover from a boot loop, write a known-good `boot_a` with mtkclient:
  `python mtk.py w boot_a r1-stock-backup/boot_a.bin`.

## 4. Post-flash setup

> **adb over USB does not work in Android on the R1.** In Android the R1's USB
> is hard-wired to its own keyboard/mouse/WebUSB bridge (that's how the wheel
> and button reach the system), so no adb channel appears — the USB-mode menu
> is greyed out, and selecting *File transfer* drops the device off USB
> entirely. (fastboot over USB is unaffected; it's a separate bootloader
> gadget.) Use **wireless debugging** for every `adb` step below.

Enable wireless debugging once, right after first boot, from the device:

1. **Settings → About phone →** tap **Build number** 7× to unlock Developer
   options (it can hide itself; reach it again via **Settings → System →
   Developer options**, or the Settings search box). The oversized default UI
   makes this fiddly — the Settings **search box** is the easiest way to reach
   a buried toggle until the density is fixed.
2. **Developer options → Wireless debugging**, turn it on, then
   **Pair device with pairing code**. Note the 6-digit code and the pairing
   `IP:port`, and the separate connection `IP:port` shown on the main Wireless
   debugging screen.
3. On the computer (same network — a direct LAN/Wi-Fi subnet, not a guest
   VLAN):

```bash
adb pair <ip>:<pair-port>        # enter the 6-digit code
adb connect <ip>:<connect-port>  # the port here differs from the pair port
adb devices                      # the R1 shows as <ip>:<connect-port>  device
```

The connection port changes on every reboot, but the pairing persists —
after a reboot you only need `adb connect <ip>:<new-port>` with the new port
from the Wireless debugging screen.

Then fix the display for the small (480×640, physical density 320) screen:

```bash
adb -s <ip>:<port> shell wm density 200   # try 160 (smaller UI) to 220 (larger); override persists across reboots
adb -s <ip>:<port> shell settings put system font_scale 1.0
```

Known GSI issues:

- LineageOS's launcher (`com.android.launcher3` / Trebuchet) **crash-loops**
  on the R1's square screen. Install a lightweight launcher and set it as
  home over adb — KISS (FOSS, works well on tiny screens) is a good default:

  ```bash
  adb -s <ip>:<port> install kiss.apk   # fr.neamar.kiss from F-Droid
  adb -s <ip>:<port> shell cmd package set-home-activity fr.neamar.kiss/fr.neamar.kiss.MainActivity
  ```

  The Companion launcher replaces this once installed.
- Some builds lack `AppWidgetService`, which crashes widget-heavy apps.
- **Hardware that already works out of the box** on recent builds (confirmed
  on `lineage-21.0-20261108`): the camera and its pop-up/rotate motor,
  touch after sleep/wake, auto-rotation, and the scroll wheel. Older notes
  about a dead camera or touch-after-sleep bug do not apply to this build; if
  the camera ever stops, community reports suggest reflashing the newest stock
  `boot.img`/`vendor.img`.

### Optional: root with Magisk

Root is **not required** — on recent builds the hardware works without it, and
leaving it off keeps the device closer to the hardened goal in
[ADR-0006](adr/0006-hardened-degoogled-os.md). Add it only if you want the
power-user extras (full backups, firewall/DNS control, removing system
components). You can add it later without reflashing the OS.

Root comes from Magisk patching the R1's **stock** boot image (the
`boot_a.bin` from your backup), not a prebuilt rooted GSI (Andy Yan's light
builds don't offer a superuser variant):

1. Install the [Magisk](https://github.com/topjohnwu/Magisk/releases) APK
   (`adb -s <ip>:<port> install Magisk-v*.apk`) and push the stock boot image
   to the device
   (`adb -s <ip>:<port> push r1-stock-backup/boot_a.bin /sdcard/Download/boot_a.img`).
2. In Magisk → **Install → Select and Patch a File**, pick `boot_a.img`. It
   writes `magisk_patched-*.img` to Download.
3. Pull it and flash it from fastboot:

   ```bash
   adb -s <ip>:<port> pull /sdcard/Download/magisk_patched-<...>.img boot_magisk.img
   adb -s <ip>:<port> reboot bootloader
   fastboot -s <serial> flash boot boot_magisk.img
   fastboot -s <serial> reboot
   ```

4. **Grant root to adb (Magisk v31).** v31 has no "Apps and ADB" dropdown; root
   requests are instead granted per-caller. Set a screen lock first (Magisk's
   "User authentication" blocks grants without one), then in Magisk's
   **Superuser** list toggle **Shell (com.android.shell)** on. `adb shell su -c
   id` then returns `uid=0`.

The R1's battery is small. Work through the settings in
[battery.md](battery.md) now; they matter more than anything else for
standby time.

Optional: to use the R1 away from Wi-Fi, insert a nano-SIM and follow
[cellular.md](cellular.md) (mobile data, APN, what the launcher does offline).

## 5. Capture your hardware key codes

The PTT button and wheel codes are not documented and may differ between
builds. Record them and put them in your key map (see
[configuration.md](configuration.md#hardware-key-map)).

```bash
adb -s <ip>:<port> shell getevent -lt
# Press PTT, then scroll the wheel each way and press it.
# Note the input device and KEY_* name for each.
```

Input devices seen on `lineage-21.0-20261108`:

| Device | Hardware | Notes |
|--------|----------|-------|
| `mtk-kpd` | keypad | |
| `mtk-pmic-keys` | PMIC keys | PTT / power |
| `och1970_holl_key` | scroll wheel (AK09970 hall sensor) | emits `EV_KEY KEY_DOWN` on rotation |
| `mtk-tpd` | touchscreen | |
| `mt63xx-accdet` | headset detect | |

The wheel registers as `KEY_DOWN` presses as it turns. If you find codes that
differ from the defaults, please open an issue or PR so the defaults improve
for everyone.

## 6. Harden the device

Work through the checklist in [security.md](security.md): passphrase, apps
from F-Droid only, radios off, private DNS. Turn wireless debugging off last,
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
3. If that fails, write back your backup: `python mtk.py wl r1-stock-backup`.

## When something goes wrong

```mermaid
flowchart TD
    S[Something is wrong] --> Q1{adb or fastboot<br/>sees the device?}
    Q1 -- "no (fastboot)" --> C1[Try another data cable and a direct USB port.<br/>Windows: Google USB and MediaTek drivers]
    Q1 -- "no (adb, in Android)" --> C1b[adb never appears over USB on the R1.<br/>Use wireless debugging over Wi-Fi]
    Q1 -- "fastboot hangs (0e8d:201c)" --> C2[pyusb_fastboot.py<br/>from frogmoses/rabbit-r1]
    Q1 -- yes --> Q2{Stuck on the<br/>boot logo?}
    Q2 -- "under 15 min" --> W[Wait. First boot is slow]
    Q2 -- "over 20 min, or boot loop" --> C3[mtkclient: write boot_a<br/>from your backup]
    C3 --> Q3{Boots now?}
    Q3 -- no --> R[Revert to stock]
    Q2 -- "boots, launcher crashes" --> C4[Install the Companion<br/>or another launcher]
    Q2 -- "boots, camera dead" --> C5[Reflash newest stock<br/>boot.img and vendor.img]
```

If the Flash Tool never shows the device: use Chrome or Edge, power the R1
fully off, click **Enter Fastboot Mode** first and only then plug in.
