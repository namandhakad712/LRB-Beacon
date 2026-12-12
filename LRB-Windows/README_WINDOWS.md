# LRB-Windows — Laptop Ground Station

Research companion for **LRB-Android**: receives (and optionally transmits)
LRB beacons over BLE, logs the same CSV schema as the Android receiver.

## Files
| File | Purpose |
|---|---|
| `lrb_payload.py` | Canonical payload codec (CRC-8/CRC-16, build/parse). Shared test vectors validate the Kotlin mirror. Run `python lrb_payload.py --selftest`. |
| `lrb_station.py` | Tk GUI ground station: signal-strength meter anchored to the −96/−103 dBm silicon floors, per-device table, dedup-colored packet log, editable PL0/n priors (logged per CSV row), SHA-256 manifest on stop. `--selftest` runs the wire-format proof without BLE/Tk; `--console` delegates to the CLI logger. |
| `lrb_logger.py` | bleak-based scanner → `scan_events.csv` + `manifest.json` (same columns as the Android receiver). |
| `windows_advertiser.py` | WinRT `BluetoothLEAdvertisementPublisher` beacon (Windows→Android test). |
| `lrb_station_exe_entry.py` | PyInstaller entry point — CI builds `LRB-GroundStation.exe` (single file, deps bundled). |
| `dist/` | Local build output (git-ignored): `LRB-GroundStation.pyz` sources-only zipapp via `scripts/build_pyz.sh`. |
| `requirements.txt` | Pinned deps (`bleak>=0.22,<4`). |

## Install & run (Windows 10/11)
```
pip install -r requirements.txt
python lrb_station.py                # GUI ground station
python lrb_station.py --selftest     # wire-format proof (no BLE/Tk needed)
python lrb_logger.py --duration 600 --outdir s01 --station-lat 12.9716 --station-lon 77.5946
python windows_advertiser.py --duration 600 --message "SOS TEST 01"
```
Ready-made binaries (`.exe` with everything bundled, plus the sources-only
`.pyz`) are attached to the GitHub **Releases** page by the CI pipeline.

## Verified PHY capabilities (learn.microsoft.com, opened 2026-12)
- **Windows 10 & 11 ≤ 23H2**: no public API to scan/advertise on LE Coded PHY.
  A Coded-PHY Android beacon is received only if the radio+driver happens to
  receive it; RSSI/log rows still carry the claimed PHY nibble.
- **Windows 11 24H2 (build 26100+)**: `BluetoothLEAdvertisementWatcher.UseCodedPhy`,
  `Publisher.PrimaryPhy/SecondaryPhy` (`BluetoothLEAdvertisementPhyType.CodedPhy`),
  and `BluetoothAdapter.IsLowEnergyCodedPhySupported` exist; enable Extended
  Advertising mode for the publisher. bleak does not yet expose these new
  properties — use the PyWinRT pattern shown in `windows_advertiser.py` when
  building a 24H2 Coded-PHY variant.
- The publisher has **no interval API** (OS advertising policy decides);
  payload is static per run (no per-packet seq updates).
- Publisher statuses: `Created/Waiting/Started/Stopping/Stopped/Aborted`.

## Radio identification
`Get-PnpDevice -Class Bluetooth -PresentOnly` (auto-captured into the manifest).

## Instrumentation note
For PHY-level ground truth (coding scheme S=2 vs S=8, exact airtime), pair the
laptop with an **nRF52840 dongle running nRF Sniffer** or **nccgroup Sniffle**
(both support LE Coded PHY + extended advertising) feeding Wireshark.
