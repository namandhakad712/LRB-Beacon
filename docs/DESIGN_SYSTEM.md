# LRB UI / UX Design System

Scope: `LRB-Android` (the operator-facing surface). Two layers are documented:
**As-built v1** — exactly what the shipped code renders, with file references — and
**Token roadmap v2** — the production-grade design-token system the app evolves toward.
No invented values: every v1 number below is read from the source files cited.

---

## 1. Design principles

1. **Instrumentation first** — the screen is a lab instrument, not a consumer app. Machine truth (IDs, dBm, counters) is always visible, monospaced, and never rounded behind the user's back.
2. **One-screen control** — the entire experiment (fingerprint → TX config → RX config → live view → markers → export) is a single scroll; no hidden navigation depth for critical actions.
3. **Monospace = machine truth** — every value that enters a CSV or a paper uses a monospace face; human-readable labels use the Material 3 (M3) sans stack.
4. **Dark-mode-capable, light-tuned today** — the theme is `Theme.Material3.DayNight.NoActionBar`; hardcoded light surfaces are a documented v1 debt (§7).
5. **Stats are never bare numbers** — proportions always carry their uncertainty (PRR shows its Wilson 95 % CI inline).

## 2. As-built visual hierarchy (top → bottom)

Source: `app/src/main/res/layout/activity_main.xml`. The vertical order mirrors the operator workflow:

| # | Section | Widget(s) | Notes |
|---|---|---|---|
| 1 | Capability fingerprint | `capText` | monospace 12 sp on `#F2F2F2` panel; first thing an operator verifies (`payload selftest=true`, `LE-ExtAdv`, `CodedPHY`) |
| 2 | Transmitter group | label + `spinnerPhy`, `spinnerInterval`, `editMessage`, `btnStartTx` + `btnStartTxLegacy` (equal-weight row) | "Transmitter (stranded / beacon phone)" |
| 3 | Receiver group | label + `spinnerScanMode`, `editPl0` + `editN` (model params), `btnStartRx` | "Receiver (rescuer / passerby phone)" |
| 4 | Global stop | `btnStop` ("STOP ALL") | full-width, single destructive stop |
| 5 | Live chart | `ChartView`, fixed 220 dp | RSSI time series + PRR strip (§5) |
| 6 | Live stats | `statsText` | monospace 12 sp, refreshed at 2 Hz (`MainActivity.observe()`) |
| 7 | Field markers + export | `editMarker`, `btnMarker`, `btnExport` ("SHARE ZIP") | distance-ground-truth bookkeeping |
| 8 | Event log tail | `logText` | monospace 10 sp, last 12 lines of `EngineHub.log` |

Hierarchy rules implemented: section headers are plain label TextViews (M3 body style), spacing between sections is an 8 dp `marginTop`, the screen container pads 12 dp, interactive controls are 48 dp tall (spinner height), and primary actions are full-width buttons while paired options share an equal-weight row.

## 3. Font system

### 3.1 As-built stack

| Role | Face | Size | Where |
|---|---|---|---|
| Data / stats / capabilities | `monospace` (platform Droid Sans Mono family) | 12 sp | `capText`, `statsText` |
| Event log tail | `monospace` | 10 sp | `logText` |
| Labels, hints, buttons, spinner items | M3 default (Roboto) | M3 defaults (body ≈ 14–16 sp) | everything else |
| Chart in-canvas labels | default paint | 26 px ≈ 13 sp | `ChartView.textPaint` |

Rationale: platform `monospace` keeps every digit glyph-aligned so counters (TX:1234, seq, µAh) do not jitter at 2 Hz refresh — chosen deliberately over a custom font to keep the APK dependency-free.

### 3.2 Token roadmap v2 (typography ramp)

| Token | Face | Size / line | Weight | Usage |
|---|---|---|---|---|
| `display` | Roboto | 28/34 | 400 | screens' title (one per screen) |
| `sectionHeader` | Roboto | 16/24 | 600 | Transmitter / Receiver group titles |
| `body` | Roboto | 14/20 | 400 | labels, hints |
| `button` | Roboto Medium | 14/20 | 500 | actions |
| `data.lg` | Roboto Mono | 16/24 | 400 | headline live metric (RSSI, PRR) |
| `data` | Roboto Mono | 12/18 | 400 | stats block, capabilities |
| `data.xs` | Roboto Mono | 11/16 | 400 | log tail (v1's 10 sp raised for accessibility) |
| feature | tabular numerals | — | — | all numeric streams |

## 4. Color tokens

### 4.1 As-built palette (the only hard-coded colors in the codebase)

| Token (v2 name) | Hex | Source file | Role |
|---|---|---|---|
| `chart.phy.1m` | `#1976D2` | `ui/ChartView.kt` | RSSI line when received on **LE 1M** |
| `chart.phy.coded` | `#7B1FA2` | `ui/ChartView.kt` | RSSI line when received on **LE Coded PHY** |
| `chart.prr.strip` | `#2E7D32` | `ui/ChartView.kt` | PRR 0–1 strip under the chart |
| `chart.grid` | `#33888888` (≈ 20 % grey) | `ui/ChartView.kt` | 5 horizontal gridlines, 1 px |
| `chart.label` | `#888888` | `ui/ChartView.kt` | in-canvas labels ("RSSI dBm", PRR caption) |
| `surface.panel` | `#F2F2F2` | `layout/activity_main.xml` | capability panel background |
| `surface.chart` | `#FAFAFA` | `layout/activity_main.xml` | chart background |
| everything else | M3 `DayNight` defaults | `values/themes.xml` (`Theme.Material3.DayNight.NoActionBar`) | dynamic light/dark scheme |

Contrast facts: `chart.label #888888` on white is ≈ 3.5 : 1 — passes WCAG AA only for the large in-chart labels it is used at; the 12 sp data surfaces use theme defaults which meet AA. The PHY color pair (blue/purple) is distinguished additionally by luminance and by the PRR caption (`PHY:` field), not by hue alone.

### 4.2 Token roadmap v2 (semantic, dark-first)

| Token | Light | Dark | Contrast target |
|---|---|---|---|
| `surface` | `#FFFFFF` | `#111318` | on-surface ≥ 4.5:1 |
| `surface.container` | `#F2F2F2` | `#1D2024` | ≥ 4.5:1 |
| `on.surface` | `#1C1B1F` | `#E2E2E9` | ≥ 4.5:1 |
| `primary` | `#1976D2` (kept) | `#9ECAFF` | ≥ 4.5:1 |
| `secondary` | `#7B1FA2` (kept) | `#E0B0FF` | ≥ 4.5:1 |
| `success` | `#2E7D32` (kept) | `#7FD88F` | ≥ 4.5:1 |
| `error` | `#B3261E` | `#F2B8B5` | ≥ 4.5:1 |
| `chart.grid` | `#33888888` | `#33AAAAAA` | decorative |
| `chart.label` | `#6B7280` | `#9AA0A6` | ≥ 4.5:1 at label size |

v2 also adds a per-PHY dash pattern (solid = 1M, dashed = Coded) so the chart stays readable under any hue vision deficiency.

## 5. Live chart specification (`ui/ChartView.kt`)

Dependency-free custom `View`; spec as implemented:

- **Canvas**: 220 dp tall; background `#FAFAFA`; 5 horizontal gridlines; label "RSSI dBm" top-left; empty state text "waiting for packets…".
- **Y axis**: fixed RSSI window **−127 … −40 dBm** (BLE practical range) — never auto-scales, so two sessions are visually comparable.
- **X axis**: session-relative time, first → last sample.
- **Series**: RSSI polyline, color-switched per received PHY (§4.1); path is split whenever PHY changes so segments never blend.
- **PRR strip**: 8 px bar at the bottom mapping 0…1 (`uniq/sent`), plus caption `PRR(uniq/sent)=x.xx  n=…  PHY: …`.
- **Refresh**: 4 Hz throttle (250 ms) via `postDelayed` loop — smooth without burning battery during 1 h campaigns.

## 6. Components inventory (as-built)

| Component | Id / class | Behaviour |
|---|---|---|
| Capability panel | `capText` | fingerprint printed at launch + after permission grant: model, SoC, API level, 8 BLE capability flags, device ID, selftest result |
| Config spinner | `Spinner` (48 dp) | TX PHY, TX interval (12-entry table 100–60 000 ms), RX scan mode |
| Action button | `Button` | START TX (extended) / START TX (legacy 1M) / START RX (dual-PHY) / STOP ALL |
| Model-param inputs | `EditText` | `PL0 dB @1m (60)`, `path-loss n (2.6)` — defaults visible in hints |
| Live chart | `ChartView` | §5 |
| Stats block | `statsText` | TX/RX state lines + telemetry one-liner + session path, 2 Hz |
| Marker bar | `editMarker`+`btnMarker` | appends to `markers.csv` with current GPS |
| Export | `btnExport` ("SHARE ZIP") | `SessionStore.shareZip` → system share sheet |
| Log tail | `logText` | last 12 engine events (`EngineHub.appendLog`, 400-line ring buffer) |
| Ongoing notification | `BeaconForegroundService` | "LRB Beacon active" + TX/RX counts + RSSI + distance, ticker 2 s, tap → activity |

## 7. Known v1 debts (tracked, not hidden)

1. `#F2F2F2` / `#FAFAFA` hard-coded light surfaces look wrong under forced dark — replace with `?attr/colorSurfaceContainer` tokens (v2 table §4.2).
2. Chart canvas colors are light-scheme only — read from theme attributes instead.
3. `logText` at 10 sp is below the 12 sp accessibility floor — v2 raises it (§3.2).
4. `Toast`-only feedback for marker/export — v2 adds inline snackbar with undo-free confirmation.
5. Single-scroll layout is correct for the lab but dense for rescue-mode use; v2 adds an "SOS mode" simplified surface (one giant TX button + battery-critical flag display).
