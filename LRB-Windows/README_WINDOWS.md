# LRB Windows Ground Station — plain-English guide (v1.2.0)

This is the laptop half of your beacon experiment: the laptop **listens**
while an Android phone sends. Tested with a Dell Inspiron 3511 on Windows 11.

---

## 60-second quick start (phone → laptop)

1. **On the phone:** install `LRB-Beacon-debug.apk`, open it, grant the two
   permissions it asks for (Nearby devices + Precise location), then tap
   **SEND · PHONE → WINDOWS GROUND STATION** and press **START TX**.
2. **On the laptop:** double-click `LRB-GroundStation.bat`
   (first run needs Python 3.8+ from python.org — the window says exactly what
   is missing if it can't run).
3. In the station window press the big **▶ START SCAN** button.
4. Watch the packets arrive: the link animation, the RSSI trace, and the
   packet log should all start moving **within a few seconds**.
5. When you are done, press **■ STOP**. The log lands in a folder like
   `lrb_win_20261218_182632/` with a `manifest.json` that carries the
   SHA-256 of every file.

**Nothing arrived after 90 seconds?** The station now tells you in plain
words instead of sitting silent: look at the red line in the PACKET LOG.
It means one of exactly three things —

- the sender phone's TX is off or crashed,
- the sender is out of range,
- or the sender is on Coded PHY, which this laptop's radio may not hear
  (normal on Windows 10/11 without 24H2 + a capable driver — use **LEGACY**
  mode on the phone for phone→laptop tests).

---

## The window, top to bottom (what each part is for)

| Part | What it is |
|---|---|
| Top status line | Green dot = listening. Counters = packets received / unique / runtime. |
| SIGNAL STRENGTH bar | How strong the beacon's signal is right now, colored by quality, with the −96/−103 dBm hardware reference floors drawn. |
| LIVE LINK | One dot flies across for every real packet received. Gray dot = duplicate (same packet heard twice — normal). |
| LIVE RSSI TRACE | Signal strength over the last 2 minutes, one point per packet. |
| DEVICES | Every beacon heard so far, strongest first, with battery % and distance. |
| PACKET LOG | Every packet with time, sequence number, signal. Green = new, gray = duplicate, red = error message you should read. |
| HOW TO USE | The 3-step instructions, always on screen. |
| Scan time + Note | The only two fields you normally touch. |
| SHOW ADVANCED | Station GPS coordinates, RSSI floor, distance-model numbers (PL0, path-loss n). Defaults are fine — leave them unless you know why. |
| ▶ START SCAN / ■ STOP | The big buttons. |

---

## If something goes wrong (read this BEFORE panicking)

**The window opened but nothing ever happens** — that's the v1.2.0 fix
working: after ~90 s of silence the log prints `no packets for 90s — beacon
silent?` with the three possible causes. Fix the sender side first.

**A red ERROR line with "session:" or "scan retry"** — the Windows Bluetooth
stack refused the scan. The station retries 3 times automatically; if it
still fails: turn Bluetooth off and on in Windows settings, make sure no
other app (or another browser tab) is using the Bluetooth scanner, and press
START again.

**The .bat says Python is missing** — install Python 3.8+ from python.org,
tick "Add python.exe to PATH" during install, then double-click the .bat again.

**The manifest.json now contains a `scan_error` field** — if it says anything
other than `null`, the scan itself died; that string is the exact OS-level
reason. Send it along with any bug report.

**Double-packets** — Bluetooth hears the same advertisement more than once.
The station marks the repeats gray and counts them as `dup`, so your unique
packet count stays honest.

---

## Command-line version (optional, for scripted runs)

```
python lrb_logger.py --duration 600 --outdir my_session --note "test 01"
```
Same CSV and manifest, no window. Same honest error reporting: if the scan
dies, the manifest says so instead of vanishing.

## Field notes from the 2026-12-18 session (why this guide changed)

- The station used to sit silently on "LISTENING" when the Windows stack
  refused the scan, and archived a header-only CSV with no manifest — you
  couldn't tell "radio dead" from "sender off". v1.2.0 writes the manifest
  in every case and states the reason in plain words.
- The settings used to sit below the fold on laptop screens; **START SCAN**
  now scrolls them into view, and everything except scan-time hides behind
  SHOW ADVANCED.

## For the researchers / power users

- `python lrb_station.py --selftest` — wire-format proof, no BLE or window needed.
- `python windows_advertiser.py --duration 600 --message "SOS TEST"` — make
  the laptop a sender for laptop→phone tests.
- Windows 10/11 ≤ 23H2 has **no public Coded-PHY scan API**; Coded-PHY
  reception depends on the radio driver. Windows 11 24H2 exposes
  `UseCodedPhy` via WinRT (not yet via bleak) — see `windows_advertiser.py`
  for the WinRT import pattern.
- CSV schema is byte-identical to the Android receiver's `scan_events.csv`;
  `manifest.json` carries per-file SHA-256, the distance model used, and the
  radio identity (`Get-PnpDevice -Class Bluetooth`).
- For PHY-level ground truth (S=2 vs S=8 coding), pair the laptop with an
  nRF52840 dongle running the nRF Sniffer (or Sniffle) feeding Wireshark.
