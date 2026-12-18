# Flashing walkthrough (illustrated)

A visual companion to the [flashing runbook](flashing.md). The runbook is the
source of truth for commands and links. This page shows what each stage looks
like, what to have ready, and what to do when a step goes sideways.

> ⚠️ Unlocking voids the R1 warranty permanently and flashing wipes the device.
> Device screens below are **illustrations**. Labels can differ between
> firmware versions.

## The whole journey

```mermaid
flowchart LR
    A[Gather tools<br/>and downloads] --> B[Back up stock<br/>partitions]
    B --> C{Developer mode<br/>offered?}
    C -- yes --> D[Official unlock]
    C -- no --> E[Community unlock<br/>r1_escape]
    D --> F[Flash vbmeta<br/>and GSI]
    E --> F
    F --> G[First boot<br/>up to 15 min]
    G --> H[Set density]
    H --> I[Capture key codes]
    I --> J[Harden device]
    J --> K[Check Duet<br/>in IronFox]
```

## Stage 0. Get everything ready

![Computer connected to the R1 with a USB-C data cable, plus the four tools needed](assets/flashing/01-desk-setup.svg)

Tick these off before you start:

- [ ] **Android platform-tools** (`adb`, `fastboot`) on your PATH. Check with `adb version`.
- [ ] **Python 3** and **[mtkclient](https://github.com/bkerler/mtkclient)** installed, with its USB drivers on Windows.
- [ ] **[Rabbit R1 Flash Tool](https://rabbit-hmi-oss.github.io/flashing)** opens in a Chromium-based browser (it uses WebUSB).
- [ ] **GSI image**: Andy Yan's LineageOS 21 `gsi_arm64_vN` (vanilla) from his [SourceForge page](https://sourceforge.net/projects/andyyan-gsi/files), unpacked to `.img`, checksum compared where published.
- [ ] **`vbmeta.img`**: the stock `vbmeta_a` from your Stage 1 backup works, because the `--disable-verity --disable-verification` flags do the disabling.
- [ ] **F-Droid APKs** for later: IronFox, Sunup, and a TTS engine such as RHVoice or eSpeak NG ([security.md](security.md)).
- [ ] A **USB-C data cable** (charge-only cables don't show up in `adb devices`).
- [ ] The R1 **charged above 50%**, **linked** to your Rabbit account, with its **IMEI** noted from Settings → About.
- [ ] An hour of uninterrupted time.

## Stage 1. Back up

Power the R1 off, start the mtkclient read, then connect the cable so the R1
comes up in preloader mode.

```bash
python3 mtk rl --skip userdata ./r1-stock-backup
```

Copy `r1-stock-backup` somewhere safe outside the repo. It's your fallback if
the official revert tool ever stops working.

## Stage 2. Unlock the bootloader

![Four illustrative R1 screens: Settings, r1, Developer mode acknowledgement, Device modification Unlock](assets/flashing/02-unlock-on-device.svg)

After step 4, open the Rabbit Flash Tool to reboot into fastboot, then:

```bash
fastboot flashing unlock
fastboot getvar unlocked     # expect: unlocked: yes
```

If **Developer mode** isn't on your firmware, use the community route in the
[runbook](flashing.md#2-unlock-the-bootloader).

## Stage 3. Flash

The device moves through several boot modes. This is where you are at each command:

```mermaid
stateDiagram-v2
    direction LR
    rabbitOS: rabbitOS (stock)
    bootloader: fastboot (bootloader)
    fastbootd: fastbootd (userspace)
    android: LineageOS GSI
    rabbitOS --> bootloader: adb reboot bootloader
    bootloader --> bootloader: fastboot -w / flash vbmeta
    bootloader --> fastbootd: fastboot reboot-fastboot
    fastbootd --> android: flash system, fastboot reboot
```

![Terminal session showing the fastboot commands that flash vbmeta and the GSI](assets/flashing/03-flash-terminal.svg)

Use your exact `.img` filename. The first boot sits on the logo for a long time, so
leave it for at least 15 minutes before you assume anything is wrong.

## Stage 4. Set the screen density

![Three mock R1 screens comparing wm density 160, 180 and 200](assets/flashing/05-density.svg)

```bash
adb shell wm density 180     # try 160–200; 'adb shell wm density reset' undoes it
```

## Stage 5. Capture key codes

![Running adb shell getevent -lt and pressing PTT and the wheel to record their key codes](assets/flashing/04-getevent.svg)

Press each control once and slowly, so every event is easy to match to a
button. Record each one in [`config/keymap.json`](configuration.md#hardware-key-map).
If your codes differ from the defaults, please open an issue so the defaults
improve for everyone.

## Stages 6 and 7. Harden, then check Duet

Follow [security.md](security.md), then
[section 7 of the runbook](flashing.md#7-check-duet-in-the-browser). Turn USB
debugging off only after all `adb` work is done.

## When something goes wrong

```mermaid
flowchart TD
    S[Something is wrong] --> Q1{adb or fastboot<br/>sees the device?}
    Q1 -- no --> C1[Try another data cable and USB port.<br/>Windows: install the MediaTek and ADB drivers]
    Q1 -- "fastboot hangs (0e8d:201c)" --> C2[Use pyusb_fastboot.py<br/>from frogmoses/rabbit-r1]
    Q1 -- yes --> Q2{Stuck on the<br/>boot logo?}
    Q2 -- "under 15 min" --> W[Wait. First boot is slow]
    Q2 -- "over 20 min, or boot loop" --> C3[mtkclient: write a known-good boot_a<br/>python3 mtk w boot_a image]
    C3 --> Q3{Boots now?}
    Q3 -- no --> R[Revert to stock:<br/>Rabbit Flash Tool, then fastboot flashing lock]
    R --> Q4{Worked?}
    Q4 -- no --> B[Restore your backup:<br/>python3 mtk wl ./r1-stock-backup]
    Q2 -- "boots, but launcher crashes" --> C4[Install any third-party launcher<br/>until the Companion launcher is in]
    Q2 -- "boots, camera dead" --> C5[Reflash newest stock<br/>boot.img and vendor.img]
```

## Image sources

The illustrations in `docs/assets/flashing/` are original SVG drawings made for
this project (Unlicense, like the rest of the repo). They show a simplified R1
and placeholder values, not real screenshots or serial numbers.
