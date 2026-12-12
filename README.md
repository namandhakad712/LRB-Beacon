# LRB — Long-Range Emergency Beacon Prototype Suite

**Can a stock Android phone beacon its GPS position 1.5 km away on a 0.01 % duty cycle — and be caught by a laptop ground station?** LRB is the complete research prototype that answers this with measured data: an Android transmitter/receiver app (BLE Extended Advertising on **LE 1M vs LE Coded PHY**), a Windows laptop ground station, a shared byte-exact payload codec, session capture with SHA-256 integrity, an analysis toolkit, and a full research paper pipeline.

Built as the engineering evidence for the **Zero-Hardware-Cost Asymmetric Emergency Protocol** pitch: ordinary phones scan at Find-My-like cost, while an SOS/critical-battery phone trades data rate for link budget (125 kbps Coded PHY, 8× FEC redundancy, ~12 dB better sensitivity) to reach 10–30× farther than 1 Mbps crowd-sourced finding networks.

[![release](https://github.com/namandhakad712/LRB-Beacon/actions/workflows/release.yml/badge.svg)](https://github.com/namandhakad712/LRB-Beacon/actions/workflows/release.yml)

**🌐 Visual explainer (GitHub Pages):** <https://namandhakad712.github.io/LRB-Beacon/> — an interactive,
visual-first walkthrough of the protocol, wire format, link-budget physics (with a live calculator using the
app's own `LinkMath` formulas), the seven field presets, the instrument UI and the evidence chain.

**Ready-to-use artifacts** ([Releases](https://github.com/namandhakad712/LRB-Beacon/releases)): every push to `main` runs the pipeline in `.github/workflows/release.yml` — wire-format selftests on the runner first, then `LRB-Beacon-debug.apk` (unit-tested, debug-signed, installable), `LRB-GroundStation.exe` (PyInstaller single-file GUI) and `LRB-GroundStation.pyz` (sources-only zipapp — `pip install bleak` required; native deps ship in the EXE) are compiled and published as **Release v1.0.0**. No fake builds: each artifact is compiled from the tagged commit.

---

## Repository layout

```
LRB-Beacon/
├── README.md                  ← you are here
├── README_LRB.md              ← build summary + verified key facts + honest limitations
├── LICENSE                    (MIT)
├── LRB-Android/               Full Android Studio project (Kotlin, minSdk 26 / target 34)
│   └── app/src/
│       ├── main/java/dev/lrb/beacon/
│       │   ├── MainActivity.kt            control surface: presets, TX/RX config, live instrument
│       │   ├── LrbApp.kt                  EngineHub — shared state flows (activity ⇄ service)
│       │   ├── ble/AdvertiserEngine.kt    TX: AdvertisingSet API, LE 1M / Coded PHY, TX-power control
│       │   ├── ble/ScannerEngine.kt       RX: dual-PHY scan, dedup, PRR + Wilson CI, distance models
│       │   ├── core/LrbPayload.kt         wire codec (CRC-8/CRC-16, 27 B legacy + 36–76 B extended frames)
│       │   ├── core/LinkMath.kt           airtime, duty cycle, Haversine, log-distance model, Wilson 95 %
│       │   ├── core/CryptoEngine.kt       optional AES-256-GCM payload protection
│       │   ├── core/DeviceIdentity.kt     persistent random 8-byte device ID
│       │   ├── presets/Presets.kt         7 scientific field presets (scenario, PHY, interval, TX dBm, priors)
│       │   ├── service/BeaconForegroundService.kt   wake lock + foreground service (typed FGS)
│       │   ├── storage/SessionStore.kt    4 CSV streams + manifest.json (SHA-256) + zip export
│       │   ├── telemetry/TelemetryCollector.kt      1 Hz battery/thermal/CPU/memory/GNSS sampler
│       │   ├── telemetry/LocationEngine.kt          GPS fixes, satellite stats, NMEA HDOP
│       │   └── ui/                        ChartView (live RSSI chart + floor guides + packet pulse)
│       │                                  MeterView (signal-strength meter, physics-anchored zones)
│       ├── main/res/                      tokens: colors (light+dark), dimens, TextAppearance scale, adaptive icon
│       └── test/java/dev/lrb/beacon/PayloadVectorTest.kt   wire-format JUnit proofs (CI gate)
├── LRB-Windows/               Laptop ground station (Python)
│   ├── lrb_payload.py         canonical codec (Kotlin mirror validated byte-for-byte, --selftest)
│   ├── lrb_station.py         Tk GUI ground station: meter, device table, dedup log, editable PL0/n
│   ├── lrb_logger.py          bleak scanner → scan_events.csv + manifest.json (same schema)
│   ├── windows_advertiser.py  WinRT BluetoothLEAdvertisementPublisher beacon (Windows→Android)
│   ├── lrb_station_exe_entry.py  PyInstaller entry (builds LRB-GroundStation.exe)
│   ├── requirements.txt       pinned deps (bleak>=0.22,<4)
│   └── dist/                  build output (git-ignored): LRB-GroundStation.pyz — sources-only,
│                              built by scripts/build_pyz.sh and by the CI release job
├── LRB-Analysis/
│   └── analyze_session.py     PRR + Wilson CI, path-loss regression (n, PL0, R²), battery drain,
│                              airtime/duty model → analysis_summary.json
├── tools/                     Build pipeline (figure + paper generators, synthetic-data validator)
│   ├── make_figures.py        → charts/f1…f7 PNG (matplotlib)
│   ├── make_paper.py          → LRB-Research-Paper.docx (python-docx, A4)
│   └── gen_synthetic_session.py → synthetic session with known ground truth (validates analysis)
└── docs/
    ├── DESIGN_SYSTEM.md            UI/UX v2: tokens, font system, meter/chart specs (as-built)
    ├── PRESETS.md                  field-preset science: loss terminology, calibration protocol, QA gates
    ├── USAGE_PHONE_TO_PHONE.md     step-by-step: two Android phones, field campaign
    ├── USAGE_PHONE_TO_LAPTOP.md    step-by-step: Windows ground station ⇄ phone (GUI + console)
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

**Ready-to-use release (no build needed)**
1. Grab the APK + ground station from the [latest release](https://github.com/namandhakad712/LRB-Beacon/releases).
2. Sideload `LRB-Beacon-debug.apk` on the phone(s); run `LRB-GroundStation.exe` (or `python LRB-GroundStation.pyz`) on the laptop.
3. Verify integrity anywhere: `python LRB-GroundStation.pyz --selftest` → `OK`.

**Android app (two phones, from source)**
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

- **Byte-exact cross-platform codec** — `lrb_payload.py` is canonical; the Kotlin mirror asserts the *same* hex test vectors at every app start (`payload selftest OK`) AND in CI (`PayloadVectorTest` runs before any APK is packaged).
- **Release gates** — CI runs `lrb_payload.py --selftest` + `lrb_station.py --selftest` on the runner before packaging; a codec-drift release can never exist. Every artifact is compiled from the tagged commit.
- **Claimed vs received PHY logged separately** — the Android SDK cannot force S=2 vs S=8; both sides record requested *and* actual PHY, and nRF Sniffer/Sniffle capture is the recommended ground truth.
- **TX power is honest** — the UI shows the *requested* dBm (selectable +20…−21); the CSV logs requested vs stack-reported per packet.
- **Capability fingerprinting** — manifests refuse to hide unsupported controllers; the app refuses to start unsupported modes.
- **Crash-safe sessions** — every CSV row is flushed on write; a battery death still leaves a usable dataset with per-file SHA-256.

## Field presets (the experiment design, one tap each)

| Preset | PHY | Interval | Scan posture | Priors (PL0 / n) | Purpose |
|---|---|---|---|---|---|
| Open-Sky Baseline (LOS) | Coded S=8 | 1 s | LOW_LATENCY dual | 60 / 2.0 | reference leg, free-space-like prior |
| Urban Canyon (NLOS) | Coded S=8 | 500 ms | LOW_LATENCY dual | 65 / 3.2 | street-canyon realism |
| Forest / Foliage | Coded S=8 | 500 ms | LOW_LATENCY dual | 70 / 3.5 | measure canopy loss (highly moisture-dependent) |
| Indoor Multi-Wall | Coded S=8 | 300 ms | LOW_LATENCY dual | 75 / 4.0 | per-wall attenuation steps |
| Walk-Away Range Test | LE 1M | 100 ms | LOW_LATENCY dual | 60 / 2.6 | dense samples → fit n, PL0 |
| SOS Endurance | Coded S=8 | 10 s | LOW_POWER dual | 60 / 2.6 | mission case: 0.063 % duty, fuel-gauge leg |
| Laptop Ground-Station Link | LE 1M | 1 s | 1M-only | 60 / 2.6 | Windows ≤23H2 publishes uncoded 1M only |

Rationale, loss-model terminology and calibration protocol: [docs/PRESETS.md](docs/PRESETS.md).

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
