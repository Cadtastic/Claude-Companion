# Away from Wi-Fi: SIM, mobile data and the offline queue

How to give the R1 mobile data on the Android GSI, and how the launcher
behaves on mobile data and with no connection at all (F7,
[ADR-0018](adr/0018-cellular-data-saver-and-offline-queue.md)).

> **Status:** the launcher side is implemented and unit-tested. Mobile data
> on the R1 under the GSI has not been tested yet; treat the SIM steps below
> as the expected path and report what you find.

## What the R1's modem supports

From rabbit's own support pages (rabbit.tech, "rabbit working sim cards" and
"rabbit r1 sim card"):

- **Nano-SIM only.** No eSIM.
- **Data only, up to 4G LTE.** No voice calls or SMS, and no 5G. 2G/3G are
  used where LTE isn't available.
- **LTE bands:** 1, 2, 3, 4, 5, 7, 8, 12, 17, 20, 25, 26, 66, 71, 34, 38, 39,
  40, 41.
- **Carriers:** most major carriers' nano-SIMs work. MVNO, device-locked and
  region-limited SIMs often don't. In the US, rabbit reports problems on
  T-Mobile's network and the MVNOs that use it. A data-only or tablet plan is
  enough.

The GSI drives the same modem through its own radio stack, so these limits
still apply; a GSI can't add bands or eSIM.

## Set up the SIM on the GSI

```mermaid
flowchart TD
    insert["Power off, insert the nano-SIM"] --> boot[Boot the GSI]
    boot --> signal{"Signal bars in<br/>the status bar?"}
    signal -- no --> nosig["Check the SIM in a phone,<br/>check the carrier and bands above"]
    signal -- yes --> data["Settings › Network and internet › SIMs:<br/>turn on Mobile data"]
    data --> works{"Browser loads a page<br/>with Wi-Fi off?"}
    works -- yes --> done[Done]
    works -- no --> apn["Add the carrier's APN<br/>(Access Point Names)"]
    apn --> works2{"Works now?"}
    works2 -- yes --> done
    works2 -- no --> mode["Set Preferred network type to LTE,<br/>check roaming, reboot"]
```

1. **Insert the SIM** with the R1 powered off, then boot.
2. **Turn on mobile data.** **Settings › Network and internet › SIMs**, pick
   the SIM, and turn on **Mobile data**. Turn on **Roaming** only if your
   plan includes it; the launcher treats roaming as "save data" either way.
3. **Check it.** Turn Wi-Fi off and load any page in the browser. The status
   bar shows **4G** or **LTE** next to the signal bars.
4. **If there is signal but no data, add the APN.** On the same SIM page open
   **Access Point Names**, tap **+**, and enter the values your carrier
   publishes for "APN settings for Android" (at least **Name** and **APN**;
   set **APN type** to `default,supl` unless the carrier says otherwise).
   Save, select the new entry, and try again. A GSI ships a generic APN list,
   so smaller carriers are often missing from it.
5. **Still nothing?** Set **Preferred network type** to **LTE** (or LTE/3G/2G
   auto), make sure the plan is active and has data left, and reboot once.

Calls, SMS and VoLTE settings don't matter: the modem is data-only.

## What the launcher does on mobile data

The header of the walkie-talkie screen shows the connection on mobile data,
while saving data and offline (**Mobile data**, **Roaming**, **Saving data**
or **Offline**; nothing on an ordinary Wi-Fi or wired network), plus how many items are waiting (for example
"Offline · 2 waiting").

With the default `"dataSaver": "auto"`, the data saver is on whenever the
network is metered (mobile data, or a Wi-Fi network marked metered), while
roaming, or when Android's own Data Saver is on. While it is on:

| What | On Wi-Fi | Saving data |
|------|----------|-------------|
| Look photos | 1568 px, JPEG quality 85 | 1024 px, quality 75 (`network.saver`) |
| Default mode | as configured | `network.saver.modeId` if set, else unchanged |
| Speech model download | starts at once | waits for Wi-Fi (`downloadSpeechModel` to allow) |
| Questions, answers, captures | unchanged | unchanged (a few KB each) |

Speech is recognised on the device, so talking to Claude costs only the text
of the question and the answer. A Look photo is the biggest thing the
launcher sends; at the saver size it is typically around 100 to 200 KB.

## What happens with no connection

```mermaid
sequenceDiagram
    participant U as You
    participant L as Launcher
    participant Q as Offline queue
    participant C as Claude
    U->>L: Hold PTT, ask (offline)
    L->>Q: Keep the question (encrypted)
    L-->>U: "No connection. Saved; I'll ask when you're back online."
    Note over L,Q: Mobile data or Wi-Fi comes back
    Q->>C: Ask, oldest first
    C-->>Q: Answer
    Q-->>L: Answer ready
    L-->>U: Shown on the talk screen ("Asked while you were offline")
```

- **Walkie-talkie:** a question asked offline, or one whose request fails for
  lack of a connection before any answer arrives, is kept and asked once
  back online. The answer appears on the talk screen when it is free, or
  after **Show new answers**. Queued answers are shown, not spoken.
- **Look:** the photo and question are kept and asked later; the answer
  appears on the talk screen, marked "Look:".
- **Voice capture (Note):** the words are saved on the device as one note at
  once. Back online, Claude organises them, the note in the list is replaced
  by the tasks and notes, and the webhook (if on) gets them. An email draft
  is never retried: it needs you to press Send.
- **Limits:** at most 30 items and 5 photos wait at once; a new one beyond
  that is refused (and the screen says so) rather than pushing an older one
  out. Items older than 48 hours are dropped unsent. All of this is in
  [configuration.md](configuration.md#network).

The queue is sent while the launcher is running, which as the HOME app is
nearly always. It is encrypted with its own Keystore key, kept out of
backups, and emptied by **⚙ Settings › Clear history**.

## Troubleshooting

| Symptom | Likely cause | Fix |
|---------|--------------|-----|
| Header says **Offline** on a network that works in the browser | The OS's connectivity check is disabled or blocked, so Android never marks the network validated | Set `network.requireValidated` to `false` |
| Header says **Offline** behind a hotel or café login page | Captive portal not signed in | Open the browser and sign in; the queue sends once the network validates |
| "Speech model downloads on Wi-Fi" | First run on mobile data | Join Wi-Fi once, or set `network.saver.downloadSpeechModel` to `true` |
| Photos look soft on mobile data | Saver size | Raise `network.saver.maxLongEdgePx`, or set `dataSaver` to `never` |
| Queued question never answered | Expired (48 h), or the API key is missing or rejected | Check the key under **⚙ Settings › Claude API key**; expired items are dropped by design |
