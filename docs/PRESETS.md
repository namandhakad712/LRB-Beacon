# LRB Field Presets — Science, Terminology, and Calibration Protocol

The preset engine (`LRB-Android/.../presets/Presets.kt`) encodes the experiment
design for each campaign leg: PHY, beacon interval, requested TX power, scan
posture, and the **log-distance model priors** — PL0 (path loss at the 1 m
reference) and n (path-loss exponent) — that the receiver uses to turn RSSI
into a distance estimate.

## 1. The model, honestly stated

```
RSSI(d) = RSSI_1m − 10·n·log10(d)          [log-distance path-loss model]
d_est   = 10^((−PL0 − RSSI) / (10·n))      [receiver-side inverse]
```

**Priors are starting points, not ground truth.** Every scan row logs
`dist_method` (`PAYLOAD_GPS` when the Haversine from real fixes is available,
`RSSI_MODEL` otherwise) and the `pl_model_n` used. The campaign's regression
(`LRB-Analysis/analyze_session.py`: least-squares on RSSI vs 10·log10(d),
reports n, PL0, R²) replaces the priors per site. That loop — guess → measure →
refit — is the scientific point of the whole prototype.

## 2. Signal-loss terminology used in this project

| Term | Meaning here | Where it surfaces |
|---|---|---|
| Link budget | TX power − sensitivity floor; the 12 dB Coded-S=8 advantage is the Core 6.1 spec floors (−82 vs −70 dBm) and nRF52840-class silicon (−103 vs −96 dBm) | paper §4, `LinkMath.kt` |
| Path-loss exponent n | 2.0 ≈ free space; 2.6 default ground reflection; 3.2 urban; 3.5 foliage; 4.0 indoor multi-wall | priors per preset, regression output |
| Foliage/canopy loss | 2.4 GHz attenuation through vegetation; strongly moisture-dependent — the Forest leg *measures* it rather than assumes it | Forest preset |
| Multi-wall loss | per-wall attenuation steps visible as RSSI cliffs across crossings | Indoor preset, telemetry correlation |
| NLOS | non-line-of-sight: first Fresnel zone obstructed; expect n rise + fading | preset scenarios |
| PRR + Wilson 95 % CI | packet reception ratio with score-interval uncertainty, never a bare proportion | `LinkMath.wilson`, analysis toolkit |
| Duty cycle | airtime/interval — the battery currency (79 B frame @ S=8 ≈ 6.3 ms → 0.063 % at 10 s) | `LinkMath.dutyCycle`, telemetry |
| Sensitivity floor | minimum RSSI a radio demodulates; spec floors vs vendor silicon floors are both documented | MeterView ticks, chart guides |
| Requested vs reported TX power | the app asks for +20…−21 dBm; the controller clamps; both values are logged per packet | `adv_events.csv` |
| Dedup / seq-gap loss | (dev, seq) uniqueness and `(cur−last−1) mod 65536` packet-loss accounting | receivers, both platforms |

## 3. Presets (as shipped)

| Preset | PHY | Interval | TX dBm | Scan | Priors PL0/n | Scientific rationale |
|---|---|---|---|---|---|---|
| Open-Sky Baseline (LOS) | Coded | 1 s | +1 | LOW_LATENCY dual | 60 / 2.0 | Free-space-like reference. Coded PHY carries the spec-floor advantage; 1 s interval balances PRR statistics vs 0.63 % duty (79 B, S=8). |
| Urban Canyon (NLOS) | Coded | 500 ms | +1 | LOW_LATENCY dual | 65 / 3.2 | Street canyons raise n; 500 ms doubles samples per leg to keep Wilson CIs tight. |
| Forest / Foliage | Coded | 500 ms | +1 | LOW_LATENCY dual | 70 / 3.5 | Canopy loss is moisture-dependent — the leg measures it; S=8 FEC matters most under trunk multipath. |
| Indoor Multi-Wall | Coded | 300 ms | +1 | LOW_LATENCY dual | 75 / 4.0 | Per-wall RSSI cliffs; 300 ms keeps seq-gap loss resolvable across wall crossings. |
| Walk-Away Range Test | LE 1M | 100 ms | +1 | LOW_LATENCY dual | 60 / 2.6 | Densest sampling for the n-regression on the 1M baseline; expect tens-of-meters edge near ground (−96 dBm). |
| SOS Endurance | Coded | 10 s | +1 | LOW_POWER dual | 60 / 2.6 | The mission case: SOS mode, 0.063 % duty (≈5 µAh/h TX), fuel-gauge validation of the paper's reserve-runtime claim. |
| Laptop Ground-Station Link | LE 1M | 1 s | +1 | 1M-only | 60 / 2.6 | Windows ≤23H2 has no Coded-PHY advertising API; 1M-only scan keeps claimed-vs-actual PHY clean. |

TX power is selectable in the UI (+20/+10/+1/−7/−15/−21 dBm, requested) and
stack-reported per packet — the preset ships +1 dBm (`TX_POWER_HIGH`, the
phone-standard ceiling) because phone radios clamp higher requests anyway.

## 4. Calibration protocol (per site, per leg)

1. **Fix the reference point**: set station coordinates (laptop) or carry both
   phones; log a `markers.csv` row at every known distance.
2. **Start from the preset** — its priors only shape the live estimate.
3. **Collect** ≥ 200 unique packets per distance decade (interval × walk speed
   decides feasibility; the Walk-Away preset exists for exactly this).
4. **Re-fit**: `python LRB-Analysis/analyze_session.py <session_dir>` → n, PL0, R².
5. **Carry forward**: use the fitted n/PL0 as the next leg's UI priors; both
   the used prior and the fitted values live in `analysis_summary.json`.
6. **Never report model distance as measured distance** — the paper quotes
   `PAYLOAD_GPS` Haversine for ground truth; `RSSI_MODEL` rows are the
   prediction the regression is judged against.

## 5. What invalidates a leg (QA gates)

- `payload selftest=false` at app start → codec drift; stop and re-verify (CI makes this near-impossible).
- Manifest SHA-256 mismatch on any file → corrupted capture; discard the file, keep the rest.
- R² < 0.8 on the regression → site model doesn't fit (clutter regime changed mid-leg); re-run the leg.
- GNSS `hdop`/C/N₀ logged alongside — legs with degraded fix quality are flagged in analysis, not silently averaged in.
