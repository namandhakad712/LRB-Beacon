# LRB v1.0.0 — instrument UI + ground station

Everything in this release is compiled from the tagged commit by GitHub
Actions (`.github/workflows/release.yml`): the wire-format selftests run on
the runner before packaging, so Android and Windows provably share one
payload codec.

## Artifacts

| File | What it is | Requires |
|---|---|---|
| `LRB-Beacon-debug.apk` | Android transmitter/receiver app (debug-signed, installable). Material-3 instrument UI, signal-strength meter, 7 scientific field presets, TX-power control, 1 Hz telemetry, SHA-256 session manifests. | Android 8.0+; Bluetooth 5 radio for LE Coded PHY |
| `LRB-GroundStation.exe` | Windows single-file GUI ground station (PyInstaller, console attached for logs). Live meter anchored to verified silicon floors, per-device table, dedup-colored packet log, same CSV schema as Android. | Windows 10/11 + Bluetooth 5 radio |
| `LRB-GroundStation.pyz` | Same station as a sources-only zipapp (bleak is NOT bundled — native `.pyd` modules cannot load from a zip; the EXE carries the deps). | Python 3.11+ on Windows + `pip install bleak` |

## Verify before you trust it (research honesty)

- `python LRB-GroundStation.pyz --selftest` — canonical vectors + CRC tamper rejection, no BLE needed.
- Every session writes `manifest.json` with the SHA-256 of every data file.
- Distance estimates are MODEL outputs (PL0/n editable, logged per row);
  the path-loss regression in `LRB-Analysis/analyze_session.py` replaces the
  priors with per-site measurements. Priors are never presented as ground truth.

## Install

- Phone: sideload the APK (Settings → install unknown apps), grant the
  Bluetooth/location/notification permissions the app requests.
- Laptop: run the `.exe`, or `python LRB-GroundStation.pyz`.
- Guides: [docs/USAGE_PHONE_TO_PHONE.md](../docs/USAGE_PHONE_TO_PHONE.md) and
  [docs/USAGE_PHONE_TO_LAPTOP.md](../docs/USAGE_PHONE_TO_LAPTOP.md).
