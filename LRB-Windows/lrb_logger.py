#!/usr/bin/env python3
"""
LRB Windows ground station — BLE scanner (receiver side).

Listens for LRB beacons (manufacturer data, company ID 0xFFFF), decodes the
payload via lrb_payload.py (canonical codec, byte-identical to the Android
app), logs every advertisement to scan_events.csv (same schema as the Android
receiver), computes Haversine distance from the payload GPS when the station
coordinates are provided, and writes a session manifest.

Windows PHY support notes (verified 2026-12, see README):
 - Windows 10 / 11 <= 23H2: NO public API to select LE Coded PHY for scanning.
 - Windows 11 24H2 (build 26100)+: BluetoothLEAdvertisementWatcher.UseCodedPhy
   / UseUncoded1MPhy exist; actual reception depends on the radio driver.
 - bleak (used here) wraps the WinRT watcher and does not expose the new PHY
   properties yet; when a 24H2 radio is present, prefer the WinRT-native
   logger variant (see windows_advertiser.py for the WinRT import pattern).

Usage:
  pip install bleak
  python lrb_logger.py --duration 600 --outdir session_01 \
      --station-lat 12.9716 --station-lon 77.5946 --station-alt 920
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import os
import subprocess
import sys
import time
from datetime import datetime, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lrb_payload import MANUFACTURER_ID, PHY_NAMES, MODE_NAMES, parse  # noqa: E402

SCAN_HEADER = ("ts_mono_ms,ts_unix_ms,mac,dev_id,seq,claimed_phy,actual_phy_primary,"
               "actual_phy_secondary,mode,interval_ms,batt_pct,rssi_dbm,adv_tx_power,"
               "encrypted,gps_valid,lat,lon,alt_m,speed_kmh,heading_deg,gps_age_s,"
               "ts_unix_payload,message,payload_len,crc_ok,dup,"
               "station_lat,station_lon,station_alt_m,distance_m,dist_method,pl_model_n")

PL_MODEL_N = 2.6
PL0_DB = 60.0


def haversine(lat1, lon1, lat2, lon2):
    if None in (lat1, lon1, lat2, lon2):
        return None
    R = 6371008.8
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = math.radians(lat2 - lat1), math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * R * math.atan2(math.sqrt(a), math.sqrt(1 - a))


def rssi_distance(rssi):
    return 10 ** ((-PL0_DB - rssi) / (10.0 * PL_MODEL_N)) if rssi is not None else None


def radio_identity():
    """Best-effort Bluetooth radio identification via PowerShell."""
    try:
        out = subprocess.run(
            ["powershell", "-NoProfile", "-Command",
             "Get-PnpDevice -Class Bluetooth -PresentOnly | "
             "Select-Object Status,FriendlyName,InstanceId | ConvertTo-Json -Compress"],
            capture_output=True, text=True, timeout=30)
        return out.stdout.strip() or "unavailable"
    except Exception as e:
        return f"unavailable ({e})"


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser(description="LRB Windows ground-station logger")
    ap.add_argument("--duration", type=int, default=300, help="seconds to scan")
    ap.add_argument("--outdir", default=None, help="session directory")
    ap.add_argument("--station-lat", type=float, default=None)
    ap.add_argument("--station-lon", type=float, default=None)
    ap.add_argument("--station-alt", type=float, default=None)
    ap.add_argument("--min-rssi", type=int, default=-127)
    ap.add_argument("--note", default="", help="experiment note for the manifest")
    args = ap.parse_args()

    try:
        from bleak import BleakScanner
    except ImportError:
        print("bleak is required: pip install bleak")
        sys.exit(1)

    outdir = args.outdir or datetime.now(timezone.utc).strftime("lrb_win_%Y%m%d_%H%M%S")
    os.makedirs(outdir, exist_ok=True)
    csv_path = os.path.join(outdir, "scan_events.csv")
    with open(csv_path, "w", newline="") as f:
        csv.writer(f).writerow(SCAN_HEADER.split(","))

    seen = {}
    n_rows = 0
    t_start = time.monotonic()

    def fmt(x):
        if x is None:
            return ""
        if isinstance(x, float):
            s = f"{x:.7f}".rstrip("0").rstrip(".")
            return s if s else "0"
        return str(x)

    def on_detect(device, adv):
        nonlocal n_rows
        rssi = getattr(adv, "rssi", None)
        if rssi is None or rssi < args.min_rssi:
            return
        mfr = getattr(adv, "manufacturer_data", None)
        raw = None
        if mfr and MANUFACTURER_ID in mfr:
            raw = bytes(mfr[MANUFACTURER_ID])
        else:
            return
        frame = parse(raw)
        unix_ms = int(time.time() * 1000)
        mono_ms = int((time.monotonic() - t_start) * 1000)
        dist, method = None, "NONE"
        if frame:
            if frame["gps_valid"] and args.station_lat is not None:
                dist = haversine(args.station_lat, args.station_lon,
                                 frame["lat"], frame["lon"])
                method = "PAYLOAD_GPS"
            else:
                dist = rssi_distance(rssi)
                method = "RSSI_MODEL"
            key = f"{frame['device_id']}:{frame['seq']}"
            dup = key in seen
            if not dup:
                seen[key] = unix_ms
            row = [mono_ms, unix_ms, getattr(device, "address", ""), frame["device_id"],
                   frame["seq"], frame["phy"], "", "", frame["mode"], frame["interval_ms"],
                   frame["battery_pct"], rssi, fmt(getattr(adv, "tx_power", None)),
                   int(frame["encrypted"]), int(frame["gps_valid"]),
                   fmt(frame["lat"]), fmt(frame["lon"]), fmt(frame["alt_m"]),
                   fmt(frame["speed_kmh"]), fmt(frame["heading_deg"]),
                   fmt(frame["gps_age_s"]), fmt(frame["ts_unix_s"]),
                   fmt(frame["message"]), frame["payload_len"], int(frame["crc_ok"]),
                   int(dup), fmt(args.station_lat), fmt(args.station_lon),
                   fmt(args.station_alt), fmt(dist), method, PL_MODEL_N]
            with open(csv_path, "a", newline="") as f:
                csv.writer(f).writerow(row)
            n_rows += 1
            if n_rows % 10 == 0 or not dup:
                print(f"[{mono_ms/1000:7.1f}s] dev={frame['device_id'][:8]} seq={frame['seq']:>5} "
                      f"rssi={rssi:>4} dBm phy={PHY_NAMES[frame['phy']]:<9} "
                      f"mode={MODE_NAMES[frame['mode']]:<10} d={'' if dist is None else format(dist, '.0f') + ' m'} "
                      f"{'(dup)' if dup else ''}")

    print(f"LRB logger: scanning {args.duration}s -> {csv_path}")
    print("NOTE: on Windows 10/<=23H2 the OS gives no Coded-PHY scan API; a Coded-PHY")
    print("      transmitter will still be audible only if the radio+driver receive it.")
    scan_error = None
    try:
        import asyncio
        async def run():
            async with BleakScanner(detection_callback=on_detect,
                                    scanning_mode="active") as scanner:
                deadline = time.monotonic() + args.duration
                last_beat = time.monotonic()
                while time.monotonic() < deadline:
                    await asyncio.sleep(0.5)
                    if time.monotonic() - last_beat >= 15:
                        last_beat = time.monotonic()
                        print(f"[{(time.monotonic()-t_start):6.0f}s] still listening… "
                              f"{n_rows} packets so far (heartbeat)")
        asyncio.run(run())
    except KeyboardInterrupt:
        print("interrupted")
    except Exception as e:
        # THE v1.2.0 FIX: an OS-level BLE fault (adapter reset, WinRT access
        # denied, dongle unplugged) used to kill this process AFTER the CSV
        # header was written and BEFORE the manifest — leaving exactly the
        # header-only archive the field run of 2026-12-18 produced, with the
        # user never seeing why. Now: capture, report, still write the manifest.
        scan_error = f"{type(e).__name__}: {e}"
        print(f"SCAN ERROR: {scan_error}", file=sys.stderr)
        print("  -> the Bluetooth stack refused the scan. On Windows check:",
              file=sys.stderr)
        print("     1) Bluetooth is ON  2) no other app holds the scanner",
              file=sys.stderr)
        print("     3) retry once — WinRT watcher faults are often transient",
              file=sys.stderr)

    if scan_error is None and n_rows == 0:
        print(f"[{(time.monotonic()-t_start):6.0f}s] NO LRB PACKETS RECEIVED — honest verdict:")
        print("     scanner ran the full duration and heard nothing. Either the")
        print("     sender is off / crashed, out of range, or on a PHY this radio")
        print("     cannot hear (Coded PHY needs Win 11 24H2 + capable driver).")

    manifest = {
        "protocol": "LRB", "platform": "windows/bleak",
        "app_version": "1.2.0",
        "started_unix_ms": int(t_start * 1000) if False else int((time.time() - (time.monotonic() - t_start)) * 1000),
        "duration_s": args.duration, "rows": n_rows, "unique_pkts": len(seen),
        "scan_error": scan_error,
        "station": {"lat": args.station_lat, "lon": args.station_lon, "alt_m": args.station_alt},
        "model": {"pl0_db": PL0_DB, "path_loss_n": PL_MODEL_N},
        "note": args.note, "radio_identity": radio_identity(),
        "files_sha256": {"scan_events.csv": sha256_file(csv_path)},
    }
    with open(os.path.join(outdir, "manifest.json"), "w") as f:
        json.dump(manifest, f, indent=2)
    verdict = f"SCAN ERROR ({scan_error})" if scan_error else \
        (f"NO PACKETS (scanner healthy)" if n_rows == 0 else f"{n_rows} rows")
    print(f"done: {verdict}, {len(seen)} unique packets -> {outdir}")


if __name__ == "__main__":
    main()
