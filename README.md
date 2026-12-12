# LRB — Long-Range Emergency Beacon Prototype Suite

**Can a stock Android phone beacon its GPS position 1.5 km away on a 0.01 % duty cycle — and be caught by a laptop ground station?** LRB is the complete research prototype that answers this with measured data: an Android transmitter/receiver app (BLE Extended Advertising on **LE 1M vs LE Coded PHY**), a Windows laptop ground station, a shared byte-exact payload codec, session capture with SHA-256 integrity, an analysis toolkit, and a full research paper pipeline.

Built as the engineering evidence for the **Zero-Hardware-Cost Asymmetric Emergency Protocol** pitch: ordinary phones scan at Find-My-like cost, while an SOS/critical-battery phone trades data rate for link budget (125 kbps Coded PHY, 8× FEC redundancy, ~12 dB better sensitivity) to reach 10–30× farther than 1 Mbps crowd-sourced finding networks.

---

## Repository layout

```
LRB-Beacon/
├── README.md                  ← you are here
├── README_LRB.md              ← build summary + verified key facts + honest limitations
├── LICENSE                    (MIT)
├── LRB-Android/               Full Android Studio project (Kotlin, minSdk 26 / target 34)
│   └── app/src/main/java/dev/lrb/beacon/
│       ├── MainActivity.kt            control surface: capability fingerprint, TX/RX config, live stats
│       ├── LrbApp.kt                  EngineHub — shared state flows (activity ⇄ service)
│       ├── ble/AdvertiserEngine.kt    TX: AdvertisingSet API, LE 1M / Coded PHY, legacy-1M baseline
│       ├── ble/ScannerEngine.kt       RX: dual-PHY scan, dedup, PRR + Wilson CI, distance models
│       ├── core/LrbPayload.kt         wire codec (CRC-8/CRC-16, 27 B legacy + 36–76 B extended frames)
│       ├── core/LinkMath.kt           airtime, duty cycle, Haversine, log-distance model, Wilson 95 %
│       ├── core/CryptoEngine.kt       optional AES-256-GCM payload protection
│       ├── core/DeviceIdentity.kt     persistent random 8-byte device ID
│       ├── service/BeaconForegroundService.kt   wake lock + foreground service (typed FGS)
│       ├── storage/SessionStore.kt    4 CSV streams + manifest.json (SHA-256) + zip export
│       ├── telemetry/TelemetryCollector.kt      1 Hz battery/thermal/CPU/memory/GNSS sampler
│       ├── telemetry/LocationEngine.kt          GPS fixes, satellite stats, NMEA HDOP
│       └── ui/ChartView.kt            dependency-free live RSSI chart + PRR strip
├── LRB-Windows/               Laptop ground station (Python)
│   ├── lrb_payload.py         canonical codec (Kotlin mirror validated byte-for-byte, --selftest)
│   ├── lrb_logger.py          bleak scanner → scan_events.csv + manifest.json (same schema)
│   ├── windows_advertiser.py  WinRT BluetoothLEAdvertisementPublisher beacon (Windows→Android)
│   └── requirements.txt
├── LRB-Analysis/
│   └── analyze_session.py     PRR + Wilson CI, path-loss regression (n, PL0, R²), battery drain,
│                              airtime/duty model → analysis_summary.json
├── tools/                     Build pipeline (figure + paper generators, synthetic-data validator)
│   ├── make_figures.py        → charts/f1…f7 PNG (matplotlib)
│   ├── make_paper.py          → LRB-Research-Paper.docx (python-docx, A4)
│   └── gen_synthetic_session.py → synthetic session with known ground truth (validates analysis)
└── docs/
    ├── DESIGN_SYSTEM.md            UI/UX: visual hierarchy, font system, color tokens (as-built + roadmap)
    ├── USAGE_PHONE_TO_PHONE.md     step-by-step: two Android phones, field campaign
    ├── USAGE_PHONE_TO_LAPTOP.md    step-by-step: Windows ground station ⇄ phone
    ├── METRICS_CATALOG.md          every recorded metric: column, unit, source API, formula
    ├── REFERENCES.md               47 verified references (specs, papers, DOIs)
    └── ORIGIN_IDEA.md              the original research conversation that seeded the project
```

## How the pieces talk

```
 STRANDED PHONE (TX)                       RESCUER PHONE (RX)
 AdvertisingSet API                        BluetoothLeScanner
 LE 1M | Coded PHY (S per controller)      setLegacy(false) + PHY_LE_ALL_SUPPORTED
 27 B legacy | 36–76 B extended frame  ──►  manufacturer-data filter (0xFFFF)
 GPS + battery + seq + SOS message         LrbPayload.parse() → PRR, RSSI, distance
                    │                                        │
                    ▼                                        ▼
            adv_events.csv                            scan_events.csv
            (Windows ground station joins here: lrb_logger.py RX / windows_advertiser.py TX)
                    │
                    ▼
        LRB-Analysis/analyze_session.py → analysis_summary.json → paper (tools/make_paper.py)
```

## Quick start

**Android app (two phones)**
1. Open `LRB-Android/` in Android Studio (Gradle wrapper is not bundled: let Studio generate it, or run `gradle wrapper`).
2. Build & install on both phones (Android 8.0+; Bluetooth 5 hardware for Coded PHY).
3. On first launch, confirm the capability panel: `payload selftest=true`, `LE-ExtAdv`, `CodedPHY`.
4. Phone A → **START TX (extended)** · Phone B → **START RX (dual-PHY)** — full walkthrough: [docs/USAGE_PHONE_TO_PHONE.md](docs/USAGE_PHONE_TO_PHONE.md).

**Windows laptop ground station**
```bash
cd LRB-Windows
pip install -r requirements.txt
python lrb_logger.py --duration 600 --outdir s01 --station-lat 12.9716 --station-lon 77.5946
python windows_advertiser.py --duration 600 --message "SOS TEST 01"   # Windows→Android direction
```
Full walkthrough incl. PHY-support matrix: [docs/USAGE_PHONE_TO_LAPTOP.md](docs/USAGE_PHONE_TO_LAPTOP.md).

**Analysis**
```bash
python LRB-Analysis/analyze_session.py <session_dir>          # → analysis_summary.json
python tools/gen_synthetic_session.py /tmp/lrb_synth          # ground-truth validation
python tools/make_figures.py                                  # → charts/*.png
```

## What gets measured (91 CSV columns + manifest + derived stats)

| Stream | Columns | Highlights |
|---|---|---|
| `adv_events.csv` (TX side) | 21 | requested PHY, payload length, TX setting vs stack-reported dBm, airtime µs, duty cycle, GPS + battery per packet |
| `scan_events.csv` (RX side, both platforms) | 36 (Android) / 32 (Windows) | RSSI, claimed vs actually-received PHY, dedup flag, CRC ok, Haversine / RSSI-model distance + method + model n |
| `telemetry.csv` (1 Hz) | 27 | battery µAh/µA/mV/%, charging, thermal status 0–6, CPU %, memory, doze, GNSS sats used/view, C/N₀, HDOP, app PSS |
| `markers.csv` | 7 | human distance markers with GPS |
| `manifest.json` | ~20 fields | device fingerprint, 8 BLE capability flags, experiment config, **SHA-256 of every file** |

Every formula (airtime per PHY, Haversine R=6 371 008.8 m, log-distance model, Wilson 95 % interval z=1.959963984540054, FSPL) is documented with its source in [docs/METRICS_CATALOG.md](docs/METRICS_CATALOG.md); the code lives in `LRB-Android/.../core/LinkMath.kt` and mirrors exactly in `LRB-Analysis/analyze_session.py`.

## Research integrity features

- **Byte-exact cross-platform codec** — `lrb_payload.py` is canonical; the Kotlin mirror asserts the *same* hex test vectors at every app start (`payload selftest OK`).
- **Claimed vs received PHY logged separately** — the Android SDK cannot force S=2 vs S=8; both sides record requested *and* actual PHY, and nRF Sniffer/Sniffle capture is the recommended ground truth.
- **Capability fingerprinting** — manifests refuse to hide unsupported controllers; the app refuses to start unsupported modes.
- **Crash-safe sessions** — every CSV row is flushed on write; a battery death still leaves a usable dataset with per-file SHA-256.

## Platform support matrix

| Capability | Android 8+ (API 26+) | Windows 10 / 11 ≤ 23H2 | Windows 11 24H2 (build 26100+) |
|---|---|---|---|
| LE 1M advertise / scan | yes | yes (publisher) / yes (bleak) | yes |
| LE Extended Advertising | yes, capability-checked | publisher yes | yes |
| LE Coded PHY | yes, capability-checked (`isLeCodedPhySupported`) | **no public API** | `UseCodedPhy` / `PrimaryPhy` / `IsLowEnergyCodedPhySupported` |
| Advertising interval control | yes (0.625 ms units) | none (OS policy) | none (OS policy) |

## Honest limitations (also stated in the paper)

- S=2 vs S=8 coding is decided by the controller firmware, not the app API.
- Phones differ in Extended-Advertising / Coded-PHY support; the app fingerprints capabilities into every manifest.
- `/proc/stat` may be SELinux-blocked on modern devices (logged as null).
- Battery `EXTRA_VOLTAGE` / `EXTRA_TEMPERATURE` units are vendor conventions (documented).
- The Windows publisher payload is static per run (no per-packet seq updates) and has no interval API.
- Binary deliverables (figures PNG, paper DOCX/PDF) are produced by `tools/` and kept out of git by design — regenerate them locally; the delivery bundle ships the rendered copies.

## Citation

If this prototype supports your research, cite the paper (`tools/make_paper.py` output) and this repository:

```bibtex
@misc{lrb2026,
  title  = {LRB: A Long-Range Emergency Beacon Prototype for Android Smartphones
            using Bluetooth LE Extended Advertising on LE Coded PHY},
  author = {Dhakad, Naman},
  year   = {2026},
  note   = {Prototype suite with research-grade telemetry, Android + Windows},
  url    = {https://github.com/namandhakad712/LRB-Beacon}
}
```

The complete, individually-verified reference list (Bluetooth Core Spec 6.1, Android/Microsoft API docs, PoPETs Find-My analysis, BLE 5 PHY field studies, Wilson 1927, ITU-R P.526…) is in [docs/REFERENCES.md](docs/REFERENCES.md).

## License

MIT — see [LICENSE](LICENSE).
