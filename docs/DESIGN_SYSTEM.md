# LRB UI / UX Design System — v2 as-built

Scope: `LRB-Android` (operator surface) and `LRB-Windows/lrb_station.py` (ground
station). Every value below is read from the shipped source files cited — no
invented numbers. v1's token roadmap (§4.2/§3.2 of the old doc) is now
**implemented**; remaining debts are in §8.

---

## 1. Design principles

1. **Instrumentation first** — the screen is a lab instrument, not a consumer app. Machine truth (IDs, dBm, counters) is always visible, monospaced, and never rounded behind the user's back.
2. **One-screen control** — the entire experiment (fingerprint → preset → TX config → RX config → live instrument → markers → export) is a single scroll; no hidden navigation depth for critical actions.
3. **Monospace = machine truth** — every value that enters a CSV or the paper uses a monospace face; human-readable labels use the M3 sans stack.
4. **Day & night shipped** — `Theme.Material3.DayNight.NoActionBar` plus full semantic palettes in `values/colors.xml` (light) and `values-night/colors.xml` (dark).
5. **Stats are never bare numbers** — PRR carries its Wilson 95 % CI inline; distance always names its model (`PL0`, `n`); requested-vs-actual is never collapsed into one number.
6. **Color means one thing everywhere** — PHY data hues are identical in the app, the Windows GUI, and the paper figures.

## 2. Visual hierarchy (as-built, top → bottom)

Source: `app/src/main/res/layout/activity_main.xml`. Sections are elevated
`MaterialCardView`s (`@style/Widget.LRB.Card`: 16 dp radius, 1 dp elevation,
12 dp content padding) on the `lrb_bg` canvas, mirroring the operator workflow:

| # | Card | Contents |
|---|---|---|
| 1 | **Identity** | `TextAppearance.LRB.Title` app name, subtitle, `capText` mono panel (fingerprint + `payload selftest=true` first thing) |
| 2 | **Field preset** | `spinnerPreset` + `presetInfo` mono panel — the experiment design (scenario + rationale) visible before any control |
| 3 | **Instrumentation** | `MeterView` (132 dp) → `ChartView` (200 dp) → `statsText` mono panel; the three live readouts in decreasing granularity |
| 4 | **Transmitter** | labeled rows: PHY → TX power → interval → message → START TX · EXTENDED (filled primary) / START TX · LEGACY 1M (outlined) |
| 5 | **Receiver** | scan posture spinner → PL0/n row → START RX · DUAL-PHY (filled coded-orange — the reach color) |
| 6 | **Session** | STOP ALL (filled danger red, isolated top) → marker row → log tail mono panel |

Hierarchy rules: `4-pt` spacing scale (`lrb_space_*`), controls 48 dp
(`lrb_control_height`), label style `TextAppearance.LRB.Label` (12 sp bold,
+4 % tracking) above every input, one filled action per card and outlined for
secondary choices, destructive action isolated in its own card.

## 3. Font system (as-built)

Two families, five steps — `res/values/styles.xml`:

| Token | Face | Size / line | Weight | Usage |
|---|---|---|---|---|
| `TextAppearance.LRB.Title` | sans-serif-medium | 26 sp | 500 | app title (one per screen) |
| `TextAppearance.LRB.SectionTitle` | sans-serif-medium | 16 sp | 500 | card titles |
| `TextAppearance.LRB.Subtitle` | sans | 14 sp | 400 | explanatory line under title |
| `TextAppearance.LRB.Label` | sans | 12 sp, +0.04 tracking | 700 | control labels |
| `TextAppearance.LRB.Mono` | monospace | 13/18 sp | 400 | primary data (`capText`-class content) |
| `TextAppearance.LRB.MonoSmall` | monospace | 11/15 sp | 400 | stats, preset info, log tail |

Rationale: platform monospace keeps every digit glyph-aligned so counters do
not jitter at 2–4 Hz refresh; the sans/mono split makes "what I choose"
visually distinct from "what the machine measured". 11 sp log text is a
documented trade-off (density vs accessibility) — §8.

## 4. Color system (as-built, light + dark)

### 4.1 Psychology

| Token | Light | Dark | Meaning |
|---|---|---|---|
| `lrb_primary` | `#1976D2` | `#5B9BDF` | instrument blue — trust, primary TX action |
| `lrb_phy_1m` | `#0077BB` | same | **data identity: LE 1M** (paper Figure palette) |
| `lrb_phy_coded` | `#EE7733` | same | **data identity: LE Coded** (paper Figure palette) |
| `lrb_phy_s2` | `#009988` | same | data identity: Coded S=2 nibble |
| `lrb_ok` | `#2E7D32` | `#66BB6A` | excellent signal / PRR strip (unchanged from v1 chart) |
| `lrb_good` | `#1976D2` | `#5B9BDF` | good zone |
| `lrb_warn` | `#F9A825` | `#FBC02D` | degraded — attention without alarm |
| `lrb_weak` | `#EF6C00` | `#FFA040` | near the 1M silicon floor |
| `lrb_danger` | `#C62828` | `#EF5350` | below 1M floor / STOP action |
| `lrb_bg` / `lrb_surface` / `lrb_surface_alt` | `#F4F5F7` / `#FFFFFF` / `#EDF0F4` | `#101214` / `#1A1D21` / `#22262B` | canvas / cards / mono panels |

Key decisions:
- **PHY hues never change between themes** — a packet's color must mean the
  same thing on any device, in any theme, and match the paper. Theme-dependent
  tokens are only chrome.
- The signal gradient green→blue→amber→orange→red reads universally as signal
  health and is anchored to *physics*, not decoration (§5).
- Primary action blue ≠ PHY blue by luminance and context (buttons vs lines).

### 4.2 Source of truth

`values/colors.xml`, `values-night/colors.xml`. Canvas-drawn components
(`ChartView`, `MeterView`) carry the PHY/palette hex inline, commented as
mirroring the token file — flagged as the last hard-coded surface in §8.

## 5. MeterView — the signal-strength meter (`ui/MeterView.kt`)

- **Mapping**: RSSI −110 dBm (empty) → −40 dBm (full), linear; 14 dp rounded track.
- **Physics-anchored zones**: ≥ −60 excellent (ok), ≥ −75 good, ≥ −85 amber,
  ≥ −96 orange (nRF52840-class **LE 1M silicon floor −96 dBm**), < −96 red
  (only **Coded S=8, −103 dBm silicon floor** still reaches).
- **Floor ticks** drawn at −96 (`1M`) and −103 (`S8`) — the operator sees
  remaining margin against real receiver physics, not arbitrary bars.
- **Packet pulse**: every new unique packet fires an expanding, fading ring at
  the fill edge (450 ms) — the UI translation of "a packet just made it".
- **Model honesty line**: `est. distance 132 m · log-dist model PL0=60 dB, n=2.60`
  or `est. distance —  (needs RX fix + TX payload GPS)`.
- **Animation**: level eases toward target (30 % per 16 ms frame); the view
  invalidates only while a transition or pulse is live (no idle burn).

## 6. ChartView v2 (`ui/ChartView.kt`)

- Same dependency-free design, 200 dp, fixed −127…−40 dBm window (sessions comparable).
- **Dashed floor guides** at −96 (`1M floor`) and −103 (`S8 floor`) with labels.
- **PHY legend chips** (blue `1M`, orange `CODED`) top-left.
- **Packet pulse ring** on the newest point (450 ms fade).
- Series color-switched per received PHY; PRR strip `lrb_ok` green + caption with Wilson CI in `statsText`.
- 4 Hz redraw throttle unchanged.

## 7. Windows GUI parity (`LRB-Windows/lrb_station.py`)

Same instrument, translated to Tkinter with the same semantics: dark canvas
(`#16181B`), identical zone thresholds and floor ticks (−96/−103), strongest-device
meter, dedup-colored packet log (green = unique, gray = duplicate), editable
PL0/n with the model logged per CSV row, and the same SHA-256 manifest on stop.
Fonts: Consolas (mono data) / Segoe UI (labels) — the Windows native equivalents
of the app's monospace/sans split.

## 8. Remaining debts (tracked, not hidden)

1. `ChartView`/`MeterView` read palette hex inline instead of `Resources.getColor` — values mirror the token files exactly; token-ize when adding a third canvas component.
2. Log tail at 11 sp (`MonoSmall`) is one point under the 12 sp comfort floor — density choice for 12-line engine history; revisit with a scrolling console view.
3. Toast-only feedback for marker/export (v1 debt, kept) — inline snackbar still future work.
4. "SOS mode" simplified surface (one giant TX button) remains future work.
