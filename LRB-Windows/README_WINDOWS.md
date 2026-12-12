# LRB-Windows — Laptop Ground Station

Research companion for **LRB-Android**: receives (and optionally transmits)
LRB beacons over BLE, logs the same CSV schema as the Android receiver.

## Files
| File | Purpose |
|---|---|
| `lrb_payload.py` | Canonical payload codec (CRC-8/CRC-16, build/parse). Shared test vectors validate the Kotlin mirror. Run `python lrb_payload.py --selftest`. |
| `lrb_logger.py` | bleak-based scanner → `scan_events.csv` + `manifest.json` (same columns as the Android receiver). |
| `windows_advertiser.py` | WinRT `BluetoothLEAdvertisementPublisher` beacon (Windows→Android test). |
| `requirements.txt` | Python deps. |

## Install & run (Windows 10/11)
```
pip install -r requirements.txt
python lrb_logger.py --duration 600 --outdir s01 --station-lat 12.9716 --station-lon 77.5946
python windows_advertiser.py --duration 600 --message "SOS TEST 01"
```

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
