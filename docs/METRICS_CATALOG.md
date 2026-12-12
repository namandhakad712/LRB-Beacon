# LRB Metrics Catalog — Everything the Prototype Records

Complete, code-grounded inventory of every metric captured by LRB. This is the
canonical reference for the research paper's measurement-taxonomy section:
**91 CSV columns** (Android) across 4 streams, the session manifest, and the
derived analysis outputs. Source of truth: `LRB-Android/.../storage/SessionStore.kt`
(header constants), `telemetry/TelemetryCollector.kt`, `core/LinkMath.kt`,
`LRB-Windows/lrb_logger.py`, `LRB-Analysis/analyze_session.py`.

Generic conventions (all streams):

- Timestamps: `ts_unix_ms` = wall clock (`System.currentTimeMillis()` /
  `time.time()`), `ts_mono_ms` = monotonic (`SystemClock.elapsedRealtime()` /
  `time.monotonic()`). Never mix them in arithmetic.
- Empty CSV field = null (the app's `csvRow()` writes `""` for null).
- Unknown-value sentinels in the wire payload: battery `255`, altitude `32767`,
  GPS age `65535`, timestamp `0`, heading `255`, speed `255`.
- Strings containing `,` are sanitized to `;`; newlines to spaces.
- Booleans are written as `true/false` (Kotlin) or `0/1` (Windows/flags).
- Doubles are written with up to 7 decimals, trailing zeros trimmed.

---

## 1. `adv_events.csv` — transmitter stream (21 columns)

Written by `AdvertiserEngine.emit()` once per beacon emission.

| # | Column | Unit / type | Source |
|---|---|---|---|
| 1 | `ts_mono_ms` | ms, monotonic | `System.currentTimeMillis()` (TX stamp) |
| 2 | `ts_unix_ms` | ms, UTC wall | same call (both TX stamps identical by design) |
| 3 | `seq` | uint16 | 16-bit rolling packet counter (`AtomicInteger`, wraps at 65536) |
| 4 | `phy` | 0–3 | **requested** PHY nibble: 0=`LE_1M`, 1=`LE_2M`, 2=`CODED_S2`, 3=`CODED_S8` |
| 5 | `interval_ms` | ms | requested beacon interval (12-entry table 100…60000) |
| 6 | `payload_len` | bytes | 27 (legacy) or 36–76 (extended) |
| 7 | `tx_setting_dbm` | dBm | requested TX power — UI-selectable +20…−21 dBm (default `TX_POWER_HIGH` = +1); the controller clamps |
| 8 | `reported_tx_dbm` | dBm | stack-calibrated value from `AdvertisingSetCallback.onAdvertisingSetStarted` (null if not successful) |
| 9 | `batt_pct` | % (−1 unknown) | `TelemetryCollector` snapshot at emit time |
| 10 | `batt_mv` | mV | `ACTION_BATTERY_CHANGED` `EXTRA_VOLTAGE` (vendor convention) |
| 11 | `gps_valid` | bool | fix younger than 30 s on the TX phone |
| 12–14 | `lat`, `lon`, `alt_m` | deg / deg / m | GNSS fix at emit time |
| 15 | `speed_kmh` | km/h | GNSS speed × 3.6 |
| 16 | `heading_deg` | deg | GNSS bearing |
| 17 | `gps_age_s` | s | fix age |
| 18 | `encrypted` | bool | AES-GCM flag (research build: off) |
| 19 | `mode` | 0–3 | 0=`BEACON`, 1=`SOS`, 2=`RANGE_TEST`, 3=`ANNOUNCE` |
| 20 | `airtime_us` | µs | `LinkMath.airtimeUs(phy, pdu)` — see §6.1 |
| 21 | `duty_cycle` | fraction | `LinkMath.dutyCycle` = (airtime µs / 1000) / interval_ms — see §6.2 |

## 2. `scan_events.csv` — receiver stream (36 columns Android / 32 Windows)

Written by `ScannerEngine.handle()` per received advertisement (Android) and
`lrb_logger.on_detect` (Windows). Same research meaning on both platforms;
Windows differences are marked.

| # | Column | Unit / type | Source |
|---|---|---|---|
| 1 | `ts_mono_ms` | ms, monotonic | receiver clock |
| 2 | `ts_unix_ms` | ms, UTC wall | receiver clock |
| 3 | `mac` | MAC string | `ScanResult.device.address` (Windows: bleak address) |
| 4 | `dev_id` | 16-hex | 8-byte LRB device identity from payload |
| 5 | `seq` | uint16 | payload sequence (dedup key = `dev_id:seq`) |
| 6 | `claimed_phy` | 0–3 | PHY the TX **requested** (payload nibble) |
| 7 | `actual_phy_primary` | enum/`LE_1M`,`LE_2M`,`CODED`,`UNUSED` | `ScanResult.getPrimaryPhy()` — PHY actually received on (Android; Windows leaves empty) |
| 8 | `actual_phy_secondary` | enum | `ScanResult.getSecondaryPhy()` (Android; Windows empty) |
| 9 | `mode` | 0–3 | payload mode nibble |
| 10 | `interval_ms` | ms | payload interval index → table value |
| 11 | `batt_pct` | % | payload battery byte (255 = unknown) |
| 12 | `rssi_dbm` | dBm | `ScanResult.getRssi()` (Android valid range −127…126) |
| 13 | `adv_tx_power` | dBm | `ScanResult.getTxPower()` (127 = absent) |
| 14 | `adv_tx_power_level` | dBm | `ScanRecord.getTxPowerLevel()` (`Int.MIN_VALUE` → empty) — Android only |
| 15 | `encrypted` | bool | payload ENC flag |
| 16 | `gps_valid` | bool | payload GPS_VALID flag |
| 17–19 | `lat`, `lon`, `alt_m` | deg / deg / m | sender position from payload |
| 20 | `speed_kmh` | km/h | payload speed byte |
| 21 | `heading_deg` | deg | payload heading (extended frames) |
| 22 | `gps_age_s` | s | payload GPS age |
| 23 | `ts_unix_payload` | s | sender's unix timestamp (extended frames) |
| 24 | `message` | UTF-8 ≤ 40 chars | SOS message |
| 25 | `payload_len` | bytes | decoded frame length |
| 26 | `crc_ok` | bool | CRC-8 (legacy) / CRC-16 (extended) verified at parse — invalid frames are dropped before logging |
| 27 | `dup` | bool | `dev_id:seq` seen before (dedup flag; raw reception still logged) |
| 28–30 | `rx_lat`, `rx_lon`, `rx_alt_m` | deg / deg / m | **receiver's** GNSS fix — Android only |
| 31 | `rx_fix_acc_m` | m | receiver fix accuracy (68 % confidence) — Android only |
| 32–33 | `rx_sats_used`, `rx_sats_view` | count | receiver GNSS constellation stats — Android only |
| 34 | `distance_m` | m | §6.3/§6.4: Haversine over both GPS fixes, or RSSI model |
| 35 | `dist_method` | enum | `PAYLOAD_GPS` / `RSSI_MODEL` / `NONE` (precedence documented) |
| 36 | `pl_model_n` | — | path-loss exponent in force at reception (default 2.6) |

**Windows column differences (32 cols):** `adv_tx_power_level` dropped;
Android `rx_*` (6 cols) replaced by `station_lat`, `station_lon`, `station_alt_m`
(the logger's fixed ground-station coordinates); `actual_phy_*` kept but always
empty (no API ≤ 23H2).

## 3. `telemetry.csv` — 1 Hz system sampler (27 columns)

Written by `TelemetryCollector` every second while a session is open, so
battery/thermal/CPU state can be correlated with RF events.

| # | Column | Unit / type | Source |
|---|---|---|---|
| 1–2 | `ts_unix_ms`, `ts_mono_ms` | ms | clocks |
| 3 | `batt_pct` | % | `ACTION_BATTERY_CHANGED` level/scale |
| 4 | `batt_mv` | mV | `EXTRA_VOLTAGE` (vendor convention, documented) |
| 5 | `charge_counter_uah` | µAh | `BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER` (fuel gauge; null if unsupported) |
| 6 | `current_ua` | µA | `BATTERY_PROPERTY_CURRENT_NOW` (sign convention per docs) |
| 7 | `charging` | bool | status `BATTERY_STATUS_CHARGING` or plugged |
| 8 | `plugged` | int | `EXTRA_PLUGGED` (0 = on battery) |
| 9 | `screen_on` | bool | `PowerManager.isInteractive` |
| 10 | `doze` | bool | `isDeviceIdleMode` |
| 11 | `powersave` | bool | `isPowerSaveMode` |
| 12 | `thermal_status` | 0–6 / −1 | `PowerManager.currentThermalStatus` (API 29+; −1 if < 29) |
| 13 | `cpu_pct` | % | Δ `/proc/stat` cpu line; **null when SELinux blocks it** (honest logging) |
| 14–15 | `mem_avail_mb`, `mem_total_mb` | MB | `ActivityManager.MemoryInfo` |
| 16 | `bt_on` | bool | adapter enabled |
| 17 | `net_online` | bool | `NetworkCapabilities.NET_CAPABILITY_INTERNET` |
| 18–19 | `gnss_sats_used`, `gnss_sats_view` | count | `GnssStatus` `usedInFix` / `satelliteCount` |
| 20 | `fix_acc_m` | m | GNSS accuracy (68 % confidence) |
| 21–23 | `lat`, `lon`, `alt_m` | deg / deg / m | GNSS fix |
| 24 | `speed_mps` | m/s | GNSS speed |
| 25 | `cn0_avg_dbhz` | dB-Hz | mean C/N₀ of satellites used in fix |
| 26 | `hdop` | — | NMEA `$GPGGA`/`$GNGGA` field 8 |
| 27 | `app_pss_kb` | kB | `Debug.getPss()` (null if unavailable) |

## 4. `markers.csv` — human distance markers (7 columns)

`ts_unix_ms, label, note, lat, lon, alt_m, acc_m` — one row per **MARK** press
with the receiver's current fix; anchors the distance-binning in analysis.

## 5. `manifest.json` — session integrity block

Written at export; keys:

| Key | Contents |
|---|---|
| `protocol`, `protocol_version`, `app_version` | `LRB`, `1`, `1.0.0` |
| `started_unix_ms`, `ended_unix_ms` | session wall-clock bounds |
| `device_id` | persistent 8-byte identity, hex |
| `device` | `model`, `manufacturer`, `board`, `hardware`, `soc_model` (API 31+), `android_release`, `sdk_int` |
| `capabilities` | `le_extended_advertising`, `le_coded_phy`, `le_2m_phy`, `le_periodic_advertising`, `multiple_advertisement`, `offloaded_filtering`, `offloaded_scan_batching`, `le_max_advertising_data_length` |
| `experiment` | TX/RX config summaries, device id hex |
| `files_sha256` | **SHA-256 of every file in the session** (tamper-evident dataset) |

Windows manifests additionally carry `platform`, `station{}`, `model{pl0_db, path_loss_n}`, `radio_identity` (PowerShell `Get-PnpDevice` JSON).

## 6. Formulas (exact, as implemented in `core/LinkMath.kt`)

### 6.1 Packet air time (µs), Bluetooth Core Spec 6.1 Vol 6 Part B

| PHY | Formula | Valid PDU range |
|---|---|---|
| LE 1M | `T = 64 + 8·PDU` | 2…258 octets |
| LE Coded S=2 | `T = 382 + 16·(PDU + 3)` | 462 µs minimum (PDU = 2) |
| LE Coded S=8 | `T = 400 + 64·(PDU + 3)` | |

LE 2M is conservatively treated as LE 1M. PDU estimate for our frames:
`PDU = 2 + 6 + 3 + payload_octets`.

### 6.2 Duty cycle
`duty = (airtime_µs / 1000) / interval_ms` — fraction of time the radio is on air.

### 6.3 Great-circle distance (Haversine)
`a = sin²(Δφ/2) + cos φ₁ · cos φ₂ · sin²(Δλ/2)`; `d = 2·R·atan2(√a, √(1−a))`
with **R = 6 371 008.8 m** (IUGG mean Earth radius).

### 6.4 Log-distance path-loss model
`RSSI(d) = Ptx − PL0 − 10·n·log₁₀(max(d, 1))`; inverse
`d = 10^((Ptx − PL0 − RSSI) / (10·n))`. App defaults: `Ptx = +4 dBm effective`,
`PL0 = 60 dB @ 1 m`, `n = 2.6`. Model parameters are logged with every distance row.

### 6.5 Wilson score interval (95 %), used for PRR
`p̂ ± z·√( p̂(1−p̂) + z²/(4n) ) / n`, all over `1 + z²/n`, with
**z = 1.959963984540054**; clamped to [0, 1]. PRR itself = unique receptions / sent packets.

### 6.6 Free-space path loss (Friis / ITU-R P.525)
`FSPL = 20·log₁₀(4π·d·f / c)`, d in m, f in Hz, c = 299 792 458 m/s.

### 6.7 Reserve-runtime projection
`avg_mA = duty·I_tx + I_base`; `runtime_h = battery_mAh / avg_mA`
(e.g. emergency-reserve scenarios; I_tx ≈ radio-on current, I_base ≈ system base current).

## 7. Derived analysis outputs (`analysis_summary.json`)

Produced by `LRB-Analysis/analyze_session.py` per session directory:

| Block | Fields | Definition |
|---|---|---|
| `phys[<claimed_phy>]` | `packets`, `unique`, `prr`, `prr_wilson95[lo,hi]`, `rssi_mean_dbm`, `rssi_sigma_db`, `max_distance_m` | per-PHY reception statistics (sample std-dev, n−1) |
| `prr_distance_bins[]` | `bin[lo,hi] m`, `phy`, `unique_packets` | unique packets per distance bin (bins = `--n-bins`, default 6) |
| `path_loss_regression[<phy>]` | `pl0_at_1m_db`, `path_loss_n`, `r2`, `points` | OLS fit of `RSSI = a − 10n·log₁₀(d)`; slope/−10 gives n; ≥ 5 points and ≥ 2× distance span required |
| `battery` | `samples`, `duration_h`, `drain_mAh`, `drain_rate_mAh_per_h`, `charge_counter_first/last_uAh` | fuel-gauge delta over the session (1 Hz) |
| `tx_model` | `adv_packets`, `airtime_us_last`, `duty_cycle_last` | airtime/duty from the TX stream |

Validation: `tools/gen_synthetic_session.py` emits a synthetic session with
**known ground truth** (n = 2.6, PL0 = 60, battery drain 198 mAh/h) — the
toolkit must recover those values before any field data is trusted.

## 8. Wire payload summary (what the metrics describe)

Canonical codec: `LRB-Windows/lrb_payload.py` (Kotlin mirror `core/LrbPayload.kt`,
validated byte-for-byte against shared hex vectors at every app start).
Manufacturer-specific data, company ID **0xFFFF**; all multi-byte fields **big-endian**.

- **Legacy frame — 27 B** (fits the 31-octet legacy adv minus 3 B AD header):
  magic `4C 52` · ver|phy|mode (1 B) · flags (1 B) · device_id (8 B) · seq (2 B) ·
  battery (1 B) · lat i32·1e7 (4 B) · lon i32·1e7 (4 B) · alt i16 (2 B) · speed (1 B) ·
  **CRC-8** (poly 0x07, init 0x00).
- **Extended frame — 36…76 B** (LE Extended Advertising, ≤ 254 B budget):
  same 26-byte head · heading (deg/2) · gps_age u16 · unix u32 · msg_len u8 ·
  msg UTF-8 ≤ 40 B · **CRC-16-CCITT-FALSE** (poly 0x1021, init 0xFFFF).
- **flags**: b0 `GPS_VALID`, b1 `ENC`, b2 `BATT_CRITICAL` (≤ 3 %), b3…b6 `INTERVAL_IDX`.
- Byte-level map: figure `f5_payload_map.png` (regenerate via `tools/make_figures.py`).
