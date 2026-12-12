# LRB — Long-Range Emergency Beacon Prototype Suite

Everything delivered by this build, with verified references for every
engineering claim. Generated 2026-12-12.

## Deliverables

| Folder / file | What it is |
|---|---|
| `LRB-Android/` | Full Android Studio project (Kotlin, minSdk 26 / target 34). Transmitter (LE Extended Advertising on LE 1M / LE Coded PHY, legacy-1M baseline), dual-PHY receiver, 1 Hz telemetry (battery µAh/µA/mV, thermal, CPU, memory, GNSS constellation stats, NMEA HDOP), session CSV storage (adv/scan/telemetry/markers + manifest with SHA-256), live in-app chart, foreground service + wake lock. |
| `LRB-Windows/` | Laptop ground station: `lrb_logger.py` (bleak scanner, same CSV schema), `windows_advertiser.py` (WinRT publisher beacon), `lrb_payload.py` (canonical codec, self-tested against identical vectors as the Kotlin app). |
| `LRB-Analysis/` | `analyze_session.py`: PRR + Wilson 95% CI, path-loss regression (n, PL0, R²), battery drain (mAh/h), airtime/duty model. Validated on a synthetic session with known ground truth. |
| `LRB-Research-Paper.docx` / `.pdf` | Full research paper: complete measurement taxonomy (every metric, formula, API source), link-budget theory, protocol spec, field-campaign design, verified references. |
| `charts/` | All paper figures (PNG, verified non-blank). |

## Verified key facts (each opened by the research agents)
- Core Spec 6.1 (2025-04-29): LE 1M/2M sensitivity floor −70 dBm, Coded S=2 −75, S=8 −82 (Vol 6 Part A) → +12 dB budget for S=8; S=2 min packet 462 µs.
- nRF52840 silicon: −96 / −99 / −103 dBm @ 1M / S=2 / S=8; measured link budgets 129 dB (1M) vs 137 dB (125 kbps) with front-end PA.
- Android API 26+: `AdvertisingSetParameters` (interval in 0.625 ms units, 160 min = 100 ms), `setPrimaryPhy/setSecondaryPhy(PHY_LE_CODED)`, capability checks `isLeExtendedAdvertisingSupported()` / `isLeCodedPhySupported()`; scanning `setLegacy(false)` + `setPhy(PHY_LE_ALL_SUPPORTED)`; `ScanResult.getPrimaryPhy()` reports received PHY. **S=2 vs S=8 coding choice is not app-controllable** — controller decides; nRF Sniffer/Sniffle gives ground truth.
- Windows: Coded-PHY APIs only from Win11 24H2 (build 26100) — watcher `UseCodedPhy`, publisher `PrimaryPhy/SecondaryPhy`, `IsLowEnergyCodedPhySupported`; publisher has no interval API. bleak scans but never advertises.
- Apple Find My: one 28-byte-key legacy advertisement every ~2 s (PoPETs 2021, DOI 10.2478/popets-2021-0045); Google Find Hub: crowdsourced, E2E-encrypted, Android 9+ finders.
- Prior art: Spörk et al. DOI 10.1145/3331052.3332471; Karvonen et al. DOI 10.1007/978-3-030-02819-0_18 (>2× outdoor range for coded); Sheikh et al. DOI 10.1155/2021/8842919.

## Honest limitations (stated in the paper too)
- Android SDK cannot force S=8 coding — the payload nibble records the *requested* PHY; the receiver logs the PHY the packet was *received on*; sniffing hardware resolves S=2/S=8 ground truth.
- Phones differ in Extended-Advertising/Coded-PHY controller support — the app fingerprints capabilities into every manifest and refuses to start unsupported modes.
- `/proc/stat` may be SELinux-blocked on modern devices (logged as null); battery EXTRA_VOLTAGE/EXTRA_TEMPERATURE units are vendor conventions (documented).
- Windows ≤ 23H2 cannot scan Coded PHY by API.

## Next steps
1. Build LRB-Android in Android Studio (Gradle wrapper not bundled: open the project and let Studio generate it, or run `gradle wrapper`).
2. Bench test: two phones, confirm capability panel, run self-test (must say `payload selftest OK`).
3. Field campaign per paper §6; export zips; run `LRB-Analysis/analyze_session.py <dir>`; paste `analysis_summary.json` into the paper's results section.
