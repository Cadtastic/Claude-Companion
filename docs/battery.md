# Battery life

The R1 has a small battery (3.45 Wh according to the iFixit teardown, roughly
900 mAh), so how fast it drains
while you're not using it decides how long it lasts. On stock rabbitOS,
owners report about 2% an hour in standby with a SIM, and about 0.7% an hour
on Wi-Fi only. Radios and the screen matter far more than anything the
launcher does, so start with the settings below.

These figures come from community reports, not measurements on this build.
Please share your own numbers (section 2) in an issue so the defaults improve.

## 1. Settings after flashing

Work through these once the GSI boots, roughly in order of impact.

| Setting | Where | Why |
|---------|-------|-----|
| Use Wi-Fi only; turn mobile data off (or remove the SIM) when you don't need it | Settings › Network & internet | Cellular roughly triples standby drain in owner reports |
| Turn off **Mobile data always active** | Settings › System › Developer options | AOSP keeps the LTE radio up even on Wi-Fi by default |
| Screen timeout 15–30 s, low brightness, adaptive brightness on | Settings › Display | The backlight is the largest draw while the screen is on |
| Turn off **Wi-Fi scanning** and **Bluetooth scanning** | Settings › Location › Location services | Stops background scans for location accuracy |
| Bluetooth off unless in use; **Turn on Wi-Fi automatically** off | Quick settings; Settings › Network & internet › Internet › Network preferences | Fewer radios awake |
| Battery saver on a schedule (for example at 25%) | Settings › Battery › Battery saver | Doze gets stricter and the launcher's power policy saves more |
| Animation scales 0.5x | Developer options | Shorter CPU and GPU bursts |
| IronFox: one Duet tab, push through Sunup, block other sites' notifications | IronFox settings | One shared push connection lets the device sleep |

A dark theme doesn't help: the R1 has an LCD, so the backlight stays on for
black pixels.

Optional: disable system apps you never use with
`adb shell pm disable-user --user 0 <package>`. Check what each package does
first; `pm enable` undoes it.

## 2. Measure standby drain

Do this once on Wi-Fi with no SIM, and again with the SIM if you use one.
No root is needed.

1. Charge to full, then reset the counters and unplug:

   ```bash
   adb shell dumpsys batterystats --reset
   ```

2. Leave the R1 screen off overnight.
3. Read the results:

   ```bash
   adb shell dumpsys batterystats --charged > batterystats.txt
   ```

   **Screen off discharge** is in mAh. Divide it by the battery capacity
   (roughly 900 mAh) and by the screen-off hours to get % per hour. Check **Kernel Wake lock**, **Wakeup reason** and the per-app
   partial wake locks for anything that kept the device awake.
4. For a timeline, take `adb bugreport` and open it in
   [Battery Historian](https://github.com/google/battery-historian) (runs in
   Docker), or record a trace in [Perfetto](https://perfetto.dev/).

If the device never reaches deep sleep (drain stays high and wakeup reasons
are constant), the GSI may not suspend on the R1's vendor image. Report it
with your batterystats output; launcher settings can't fix that.

### Location providers

```bash
adb shell dumpsys location | grep -i provider
```

A de-Googled GSI usually has `gps`, `fused` and `passive` but no `network`
provider. Without network location, `fused` falls back to GPS, so every
location fix powers the GPS radio. Location reminders pause fixes while the
R1 sits still to limit this (see [reminders.md](reminders.md#battery)).

### Check the launcher under Doze

```bash
adb shell dumpsys battery unplug
adb shell dumpsys deviceidle force-idle
# use the launcher, then:
adb shell dumpsys deviceidle unforce
adb shell dumpsys battery reset
```

## 3. What the launcher does

- A power policy picks a tier from the battery level and the system battery
  saver: normal, saver (30% and below) or critical (10% and below). Features
  follow it; thresholds are in `config/power.json`
  ([configuration.md](configuration.md#power)).
- Location reminders run a foreground location service while you have
  places to watch. It is the launcher's largest standby cost, so it pauses
  while the R1 stays put, waits for the significant-motion sensor, and stops
  in the critical tier. Turn reminders off in `config/reminders.json`
  (`"enabled": false`) if you don't use them.
- No wake locks, no exact alarms and no always-open connection to a server.
- Dock mode keeps the screen on only while charging.
- Motion gestures run only while the launcher is on screen and pause in the
  saver and critical tiers.
- Dev pager and calendar refresh only while their screens are visible.

See [configuration.md](configuration.md) for the related settings.
