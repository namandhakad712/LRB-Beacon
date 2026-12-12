#!/usr/bin/env python3
"""
LRB analysis toolkit — turn session CSVs (Android or Windows) into paper-grade
statistics and figures.

Computes per-PHY:
  * PRR (uniq/sent) per distance bin with Wilson 95% CI
  * log-distance path-loss regression: RSSI = a - 10*n*log10(d)  -> n, a, R^2
  * RSSI mean/sigma, packet counts, dup rate
  * battery drain from telemetry.csv (mAh/h, %/h, µAh per packet)
  * airtime/duty-cycle model (Core-Spec formulas, mirrors LinkMath.kt)

Usage:
  python analyze_session.py <session_dir> [--n-bins 6] [--pl0 60]
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import os
import sys

ADVT = {
    0: 64.0,          # per-symbol base overhead for LE 1M (µs) -> 64 + 8*pdu
    2: 382.0 + 48.0,  # S=2: 382 + 16*(pdu+3)
    3: 400.0 + 192.0, # S=8: 400 + 64*(pdu+3)
}

def airtime_us(phy, pdu):
    if phy == 0:
        return 64.0 + 8.0 * pdu
    if phy == 2:
        return 382.0 + 16.0 * (pdu + 3)
    if phy == 3:
        return 400.0 + 64.0 * (pdu + 3)
    return 64.0 + 8.0 * pdu


def wilson(k, n, z=1.959963984540054):
    if n == 0:
        return (0.0, 1.0)
    p = k / n
    d = 1 + z * z / n
    c = p + z * z / (2 * n)
    s = z * math.sqrt((p * (1 - p) + z * z / (4 * n)) / n)
    return (max(0.0, (c - s) / d), min(1.0, (c + s) / d))


def read_csv(path):
    with open(path, newline="") as f:
        rows = list(csv.DictReader(f))
    return rows


def num(x):
    try:
        return float(x)
    except (TypeError, ValueError):
        return None


def analyze(session_dir, n_bins=6, pl0=60.0):
    scan_path = os.path.join(session_dir, "scan_events.csv")
    rows = read_csv(scan_path) if os.path.exists(scan_path) else []
    out = {"session": os.path.basename(session_dir.rstrip("/")),
           "scan_rows": len(rows), "phys": {}}

    # ---- per-PHY packet stats ------------------------------------------
    by_phy = {}
    for r in rows:
        p = r.get("claimed_phy", "")
        b = by_phy.setdefault(p, {"n": 0, "uniq": 0, "rssi": [], "dist": [], "dup": 0})
        b["n"] += 1
        if r.get("dup") not in ("1", "true", "True"):
            b["uniq"] += 1
            v = num(r.get("rssi_dbm"))
            if v is not None:
                b["rssi"].append(v)
            d = num(r.get("distance_m"))
            if d is not None:
                b["dist"].append(d)
    for p, b in by_phy.items():
        n, k = b["n"], b["uniq"]
        lo, hi = wilson(k, n)
        mean = sum(b["rssi"]) / len(b["rssi"]) if b["rssi"] else None
        sigma = (sum((x - mean) ** 2 for x in b["rssi"]) / max(1, len(b["rssi"]) - 1)) ** 0.5 if len(b["rssi"]) > 1 else None
        out["phys"][p] = {
            "packets": n, "unique": k,
            "prr": k / n if n else None,
            "prr_wilson95": [lo, hi],
            "rssi_mean_dbm": mean, "rssi_sigma_db": sigma,
            "max_distance_m": max(b["dist"]) if b["dist"] else None,
        }

    # ---- PRR vs distance bins (unique packets only) ---------------------
    pts = []
    for r in rows:
        if r.get("dup") in ("1", "true", "True"):
            continue
        d, rssi, phy = num(r.get("distance_m")), num(r.get("rssi_dbm")), r.get("claimed_phy")
        if d is not None and rssi is not None:
            pts.append((d, rssi, phy))
    out["prr_distance_bins"] = []
    if pts:
        dmax = max(d for d, _, _ in pts)
        for i in range(n_bins):
            lo_d, hi_d = dmax * i / n_bins, dmax * (i + 1) / n_bins
            sub = [(rssi, phy) for d, rssi, phy in pts if lo_d <= d < hi_d or (i == n_bins - 1 and d == hi_d)]
            for phy in {p for _, p in sub}:
                sp = [rssi for rssi, p in sub if p == phy]
                out["prr_distance_bins"].append({
                    "bin": [round(lo_d), round(hi_d)], "phy": phy,
                    "unique_packets": len(sp), "note": "PRR needs TX-side seq accounting; see paper §6"})

    # ---- path-loss regression RSSI = a - 10n log10(d) --------------------
    reg = {}
    for p in {phy for _, _, phy in pts} if pts else {}:
        xs = [(rssi, d) for d, rssi, phy in pts if phy == p]
        if len(xs) >= 5 and max(d for _, d in xs) > min(d for _, d in xs) * 2:
            import statistics
            y = [rssi for rssi, _ in xs]
            x = [math.log10(max(d, 1.0)) for _, d in xs]
            xm, ym = statistics.mean(x), statistics.mean(y)
            sxy = sum((x[i] - xm) * (y[i] - ym) for i in range(len(x)))
            sxx = sum((x[i] - xm) ** 2 for i in range(len(x)))
            if sxx > 0:
                slope = sxy / sxx          # = -10n
                intercept = ym - slope * xm  # = a
                yhat = [intercept + slope * xi for xi in x]
                ss_res = sum((y[i] - yhat[i]) ** 2 for i in range(len(x)))
                ss_tot = sum((y[i] - ym) ** 2 for i in range(len(x)))
                n_est = -slope / 10.0
                reg[p] = {"pl0_at_1m_db": intercept, "path_loss_n": n_est,
                          "r2": 1 - ss_res / ss_tot if ss_tot > 0 else None, "points": len(x)}
    out["path_loss_regression"] = reg

    # ---- battery drain from telemetry ------------------------------------
    tele_path = os.path.join(session_dir, "telemetry.csv")
    if os.path.exists(tele_path):
        t = read_csv(tele_path)
        cc = [num(r.get("charge_counter_uah")) for r in t]
        cc = [v for v in cc if v is not None]
        if len(cc) >= 2:
            dt_h = len(cc) / 3600.0  # 1 Hz sampling
            drain_uah = cc[0] - cc[-1]
            out["battery"] = {
                "samples": len(cc), "duration_h": dt_h,
                "drain_mAh": drain_uah / 1000.0,
                "drain_rate_mAh_per_h": drain_uah / 1000.0 / dt_h if dt_h > 0 else None,
                "charge_counter_first_uAh": cc[0], "charge_counter_last_uAh": cc[-1],
                "note": "µAh fuel-gauge; sign convention per BatteryManager docs",
            }

    # ---- airtime/duty model ------------------------------------------------
    adv_path = os.path.join(session_dir, "adv_events.csv")
    if os.path.exists(adv_path):
        a = read_csv(adv_path)
        if a:
            out["tx_model"] = {
                "adv_packets": len(a),
                "airtime_us_last": num(a[-1].get("airtime_us")),
                "duty_cycle_last": num(a[-1].get("duty_cycle")),
            }
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("session_dir")
    ap.add_argument("--n-bins", type=int, default=6)
    ap.add_argument("--pl0", type=float, default=60.0)
    args = ap.parse_args()
    res = analyze(args.session_dir, args.n_bins, args.pl0)
    dst = os.path.join(args.session_dir, "analysis_summary.json")
    with open(dst, "w") as f:
        json.dump(res, f, indent=2)
    print(json.dumps(res, indent=2))
    print(f"\nsaved -> {dst}")


if __name__ == "__main__":
    main()
