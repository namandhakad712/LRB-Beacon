# Usage Guide — Phone ↔ Laptop (Windows Ground Station)

The Windows laptop is the second experiment axis: a **fixed ground station** with a
known position. It can *receive* Android beacons (bleak logger) and *transmit* its
own beacon (WinRT publisher). It logs the **same CSV schema** as the Android
receiver, so sessions from both platforms flow into the same analysis toolkit.

---

## 0. What you need

| Item | Requirement |
|---|---|
| Laptop | Windows 10 or 11, Bluetooth 5 radio, Python **3.10+** (3.11+ for the advertiser) |
| Phone | Android 8.0+ with `LRB-Android` installed (see [USAGE_PHONE_TO_PHONE.md](USAGE_PHONE_TO_PHONE.md)) |
| Optional | nRF52840 dongle + nRF Sniffer or Sniffle for PHY-level ground truth |

> **No pairing, no firewall rules, no ports.** Everything runs over BLE
> advertising; the laptop never opens a socket.

## 1. Laptop setup

```powershell
# 1) check the radio + Windows build (24H2 = build 26100 unlocks Coded-PHY APIs)
Get-PnpDevice -Class Bluetooth -PresentOnly
winver

# 2) install the receiver dependency
cd LRB-Windows
pip install -r requirements.txt          # bleak >= 0.22

# 3) only if you will TRANSMIT from the laptop (Windows→Android):
pip install winrt-Windows.Devices.Bluetooth.Advertisement winrt-Windows.Storage.Streams
```

The logger auto-captures the radio identity (`Get-PnpDevice` JSON) into the
session manifest — keep the output in your experiment notes.

## 2. Laptop as RECEIVER (Android phone → laptop)

```powershell
python lrb_logger.py --duration 600 --outdir s01 ^
    --station-lat 12.9716 --station-lon 77.5946 --station-alt 920
```

- `--station-lat/lon/alt` = the laptop's fixed coordinates (from any maps app).
  With them, distance is computed by **Haversine from the beacon's payload GPS**
  (`dist_method=PAYLOAD_GPS`) — the highest-quality distance ground truth.
  Without them, distance falls back to the RSSI model (`dist_method=RSSI_MODEL`,
  PL0 = 60 dB, n = 2.6).
- Console prints every unique packet:
  `dev=<id> seq=<n> rssi=<dBm> phy=<PHY> mode=<MODE> d=<m>`; duplicates are
  received and logged but flagged `(dup)`.
- Output: `s01/scan_events.csv` + `s01/manifest.json` (includes SHA-256 of the CSV).

Keep the phone TX-ing as in the phone↔phone guide — nothing else changes.

### Or use the GUI ground station (`lrb_station.py` / release EXE)

```powershell
python lrb_station.py                  # Tk GUI (same CSV schema, same manifest)
# or run the released LRB-GroundStation.exe / LRB-GroundStation.pyz — zero install
```

The GUI shows the same physics-anchored signal meter (−96/−103 dBm floor
ticks), a per-device table sorted by RSSI, a dedup-coloured packet log
(green = unique, gray = duplicate), and editable PL0/n priors — every
distance row records which model produced it. `EXPERIMENT DESIGN` holds
duration, station coordinates, min-RSSI, model priors and a note; STOP
writes the SHA-256 manifest. The single-file `.exe` bundles Python + bleak;
the `.pyz` needs `pip install bleak` (sources-only by design).

### PHY reality on Windows (verified against Microsoft Learn, 2026-12)

| Windows | Coded-PHY scan API | Consequence |
|---|---|---|
| 10 / 11 ≤ 23H2 | none | A Coded-PHY Android beacon is received **only if** the radio+driver happen to receive it; rows still carry the claimed-PHY nibble |
| 11 24H2 (26100+) | `BluetoothLEAdvertisementWatcher.UseCodedPhy`, `BluetoothAdapter.IsLowEnergyCodedPhySupported` | Coded-PHY scanning possible — but **bleak does not expose the new properties yet**; use the PyWinRT pattern from `windows_advertiser.py` for a 24H2-native logger |

## 3. Laptop as TRANSMITTER (Windows → Android)

```powershell
python windows_advertiser.py --duration 600 --message "SOS TEST 01" ^
    --lat 12.9716 --lon 77.5946 --alt 920
```

- Publishes an LRB extended frame (36–76 B) via WinRT
  `BluetoothLEAdvertisementPublisher`, company ID `0xFFFF`, device id
  `A0A1A2A3A4A5A6A7`, mode `SOS`, PHY nibble `CODED_S8` (Windows ≤ 23H2
  actually sends on **LE 1M** — the nibble is the *request*; logged honestly).
- On the **phone**: START RX (dual-PHY). The laptop appears with
  `dev_id=A0A1A2A3A4A5A6A7`; the message shows in the stats line.
- Documented platform limits (also printed by the tool): the publisher has
  **no interval API** (OS advertising policy decides) and the payload is
  **static per run** (no per-packet seq updates — dedup on the phone will
  collapse repeats; that is expected and is itself a measurable behaviour).
- Status lifecycle printed live: `Created / Waiting / Started / Stopping /
  Stopped / Aborted`. `Aborted` usually means another publisher is running.

## 4. Session data flow (both directions)

```
phone SHARE ZIP ──► laptop  ┐
laptop s01/     ────────────┼──► LRB-Analysis/analyze_session.py <dir>
                            └──► tools/make_figures.py → charts/*.png
```

## 5. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| Logger sees zero devices | Bluetooth off; radio is BT 4.x without BLE advertise watching; VPN-style BLE filters | toggle BT; try `nRF Connect` app on the phone to sanity-check reception |
| Sees other devices but no LRB rows | phone TX not running, or manufacturer filter mismatch | confirm phone stats line shows `TX:<count>`; verify company id `0xFFFF` in payload hex printed by the tools |
| `rssi=None` rows | some radios omit RSSI on passive scans | keep `scanning_mode="active"` (default here) |
| Too many `(dup)` rows | normal: OS repeats advertisements | analysis dedups by `dev_id:seq`; the `dup` column keeps the raw record |
| Publisher `Aborted` | another publisher active, or radio busy | stop other BLE apps, re-run |
| Distances wrong | wrong station coordinates | measure the laptop position properly; note `--station-alt` |
| Need S=2/S=8 truth | phones log claimed vs received PHY, not coding scheme | nRF Sniffer / Sniffle + Wireshark is the ground-truth instrument (see README_LRB) |

## 6. Cross-platform test matrix for the paper

| # | TX | RX | What it proves |
|---|---|---|---|
| 1 | phone (1M legacy) | phone | Find-My-like baseline |
| 2 | phone (Coded) | phone | the range-jump claim |
| 3 | phone (1M / Coded) | **laptop** | cross-platform reception matrix |
| 4 | **laptop** (publisher) | phone | Windows→Android direction, publisher viability |
| 5 | phone | laptop + nRF sniffer | PHY ground truth for §2 rows |
