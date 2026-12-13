#!/usr/bin/env python3
"""
LRB Ground Station — Windows GUI (Tkinter, ships with Python on Windows).

Research companion to LRB-Android: receives LRB beacons over BLE, renders a
live scientific instrument (signal-strength meter anchored to verified
silicon sensitivity floors, per-device table, packet log with dedup
coloring), logs the SAME CSV schema as the Android receiver, and writes a
SHA-256-verified session manifest. Model priors (PL0, path-loss n) are
editable in the UI — both the UI estimate and the CSV row record the model
used, and the analysis toolkit re-fits them per site (priors != ground truth).

CLI mode is preserved via --console (delegates to lrb_logger.main()).

Usage:
  python lrb_station.py                 # GUI
  python lrb_station.py --console --duration 600 --outdir s01
  python lrb_station.py --selftest      # wire-format vectors, no BLE/Tk needed
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import os
import queue
import subprocess
import sys
import threading
import time
from datetime import datetime, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lrb_payload import MANUFACTURER_ID, PHY_NAMES, MODE_NAMES, parse  # noqa: E402

# Exact same columns as lrb_logger.py and the Android receiver.
SCAN_HEADER = ("ts_mono_ms,ts_unix_ms,mac,dev_id,seq,claimed_phy,actual_phy_primary,"
               "actual_phy_secondary,mode,interval_ms,batt_pct,rssi_dbm,adv_tx_power,"
               "encrypted,gps_valid,lat,lon,alt_m,speed_kmh,heading_deg,gps_age_s,"
               "ts_unix_payload,message,payload_len,crc_ok,dup,"
               "station_lat,station_lon,station_alt_m,distance_m,dist_method,pl_model_n")

SILICON_FLOOR_1M = -96   # nRF52840-class @ 1 Mbps (vendor datasheet)
SILICON_FLOOR_S8 = -103  # nRF52840-class @ LE Coded S=8


def haversine(lat1, lon1, lat2, lon2):
    if None in (lat1, lon1, lat2, lon2):
        return None
    R = 6371008.8
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = math.radians(lat2 - lat1), math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * R * math.atan2(math.sqrt(a), math.sqrt(1 - a))


def fmt(x):
    if x is None:
        return ""
    if isinstance(x, float):
        s = f"{x:.7f}".rstrip("0").rstrip(".")
        return s if s else "0"
    return str(x)


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def radio_identity():
    """Best-effort Bluetooth radio identification via PowerShell (Windows)."""
    try:
        out = subprocess.run(
            ["powershell", "-NoProfile", "-Command",
             "Get-PnpDevice -Class Bluetooth -PresentOnly | "
             "Select-Object Status,FriendlyName,InstanceId | ConvertTo-Json -Compress"],
            capture_output=True, text=True, timeout=30)
        return out.stdout.strip() or "unavailable"
    except Exception as e:
        return f"unavailable ({e})"


def zone_color(dbm):
    """Signal-health gradient anchored to verified floors (see MeterView docs)."""
    if dbm >= -60:
        return "#2E7D32"
    if dbm >= -75:
        return "#1976D2"
    if dbm >= -85:
        return "#F9A825"
    if dbm >= -96:
        return "#EF6C00"
    return "#C62828"


# ----------------------------------------------------------------------------
# Scan session: threaded bleak scanner + CSV writer + event queue for the UI
# ----------------------------------------------------------------------------

class ScanSession:
    def __init__(self, outdir, duration_s, station_lat, station_lon, station_alt,
                 min_rssi, pl0_db, pl_model_n, note, events):
        self.outdir = outdir
        self.duration_s = duration_s
        self.station = (station_lat, station_lon, station_alt)
        self.min_rssi = min_rssi
        self.pl0_db = pl0_db
        self.pl_model_n = pl_model_n
        self.note = note
        self.events = events          # queue.Queue of UI event dicts
        self.stop_flag = threading.Event()
        self.csv_path = os.path.join(outdir, "scan_events.csv")
        self.n_rows = 0
        self.n_unique = 0
        self.t_start = time.monotonic()
        self.seen = {}
        self.devices = {}             # dev_id -> (rssi, seq, phy, message, ts)
        self._csv_lock = threading.Lock()
        self.thread = threading.Thread(target=self._run, daemon=True)

    def start(self):
        self.thread.start()

    def stop(self):
        self.stop_flag.set()

    # -- worker ------------------------------------------------------------
    def _run(self):
        """Every failure path posts an error event — the GUI must never sit
        'LISTENING' on a dead worker, and _finalize always runs."""
        try:
            self._run_inner()
        except Exception as e:
            self.events.put({"type": "error", "msg": f"session: {e}"})
        finally:
            try:
                self._finalize()
            except Exception as e:
                self.events.put({"type": "error", "msg": f"finalize: {e}"})

    def _run_inner(self):
        try:
            from bleak import BleakScanner
        except ImportError:
            self.events.put({"type": "error",
                             "msg": "bleak is required: pip install bleak"})
            return
        with open(self.csv_path, "w", newline="") as f:
            csv.writer(f).writerow(SCAN_HEADER.split(","))

        import asyncio

        async def _scan():
            deadline = time.monotonic() + self.duration_s
            async with BleakScanner(detection_callback=self._on_detect,
                                    scanning_mode="active"):
                while not self.stop_flag.is_set() and time.monotonic() < deadline:
                    await asyncio.sleep(0.25)

        asyncio.run(_scan())

    def _on_detect(self, device, adv):
        rssi = getattr(adv, "rssi", None)
        if rssi is None or rssi < self.min_rssi:
            return
        mfr = getattr(adv, "manufacturer_data", None)
        if not (mfr and MANUFACTURER_ID in mfr):
            return
        raw = bytes(mfr[MANUFACTURER_ID])
        frame = parse(raw)
        unix_ms = int(time.time() * 1000)
        mono_ms = int((time.monotonic() - self.t_start) * 1000)
        dist, method = None, "NONE"
        st_lat, st_lon, st_alt = self.station
        if frame:
            if frame["gps_valid"] and st_lat is not None and st_lon is not None:
                dist = haversine(st_lat, st_lon, frame["lat"], frame["lon"])
                method = "PAYLOAD_GPS"
            else:
                dist = self._rssi_distance(rssi)
                method = "RSSI_MODEL"
            key = f"{frame['device_id']}:{frame['seq']}"
            dup = key in self.seen
            if not dup:
                self.seen[key] = unix_ms
                self.n_unique += 1
            row = [mono_ms, unix_ms, getattr(device, "address", ""), frame["device_id"],
                   frame["seq"], frame["phy"], "", "", frame["mode"], frame["interval_ms"],
                   frame["battery_pct"], rssi, fmt(getattr(adv, "tx_power", None)),
                   int(frame["encrypted"]), int(frame["gps_valid"]),
                   fmt(frame["lat"]), fmt(frame["lon"]), fmt(frame["alt_m"]),
                   fmt(frame["speed_kmh"]), fmt(frame["heading_deg"]),
                   fmt(frame["gps_age_s"]), fmt(frame["ts_unix_s"]),
                   fmt(frame["message"]), frame["payload_len"], int(frame["crc_ok"]),
                   int(dup), fmt(st_lat), fmt(st_lon), fmt(st_alt),
                   fmt(dist), method, self.pl_model_n]
            with self._csv_lock:
                with open(self.csv_path, "a", newline="") as f:
                    csv.writer(f).writerow(row)
            self.n_rows += 1
            self.devices[frame["device_id"]] = {
                "rssi": rssi, "seq": frame["seq"], "phy": frame["phy"],
                "mode": frame["mode"], "batt": frame["battery_pct"],
                "distance": dist, "method": method}
            self.events.put({"type": "packet", "mono_ms": mono_ms,
                             "dev": frame["device_id"], "seq": frame["seq"],
                             "rssi": rssi, "phy": frame["phy"], "mode": frame["mode"],
                             "dist": dist, "dup": dup, "message": frame["message"],
                             "crc_ok": frame["crc_ok"]})

    def _rssi_distance(self, rssi):
        return 10 ** ((-self.pl0_db - rssi) / (10.0 * self.pl_model_n)) \
            if rssi is not None else None

    def _finalize(self):
        manifest = {
            "protocol": "LRB", "platform": "windows/bleak-gui",
            "started_unix_ms": int((time.time() - (time.monotonic() - self.t_start)) * 1000),
            "duration_s": self.duration_s,
            "elapsed_s": round(time.monotonic() - self.t_start),
            "rows": self.n_rows,
            "unique_pkts": self.n_unique,
            "station": {"lat": self.station[0], "lon": self.station[1],
                        "alt_m": self.station[2]},
            "model": {"pl0_db": self.pl0_db, "path_loss_n": self.pl_model_n},
            "note": self.note, "radio_identity": radio_identity(),
            "files_sha256": {"scan_events.csv": sha256_file(self.csv_path)},
        }
        with open(os.path.join(self.outdir, "manifest.json"), "w") as f:
            json.dump(manifest, f, indent=2)
        self.events.put({"type": "done", "rows": self.n_rows,
                         "unique": self.n_unique, "outdir": self.outdir})


# ----------------------------------------------------------------------------
# GUI
# ----------------------------------------------------------------------------

def run_gui():
    import tkinter as tk
    from tkinter import ttk

    MONO = ("Consolas", 10)
    MONO_S = ("Consolas", 9)
    UI = ("Segoe UI", 9)

    # Instrument dark theme — the same tokens as the Android app and paper
    # figures, so phone and ground station read as one instrument system.
    BG, SURF, ALT = "#101214", "#1A1D21", "#22262B"
    FG, FG_DIM, ACCENT = "#E7EAEE", "#A8B1BC", "#EE7733"
    PHY_1M_COLOR, PHY_CODED_COLOR = "#0077BB", "#EE7733"

    root = tk.Tk()
    root.title("LRB Ground Station — long-range beacon research instrument")
    root.geometry("1060x780")
    root.minsize(860, 620)
    root.configure(bg=BG)
    style = ttk.Style(root)
    style.theme_use("clam")
    style.configure(".", background=BG, foreground=FG, fieldbackground=ALT,
                    bordercolor=ALT, lightcolor=SURF, darkcolor=SURF, troughcolor=ALT)
    style.configure("TFrame", background=BG)
    style.configure("TLabelframe", background=BG, foreground=FG, bordercolor=ALT)
    style.configure("TLabelframe.Label", background=BG, foreground=ACCENT,
                    font=("Segoe UI", 9, "bold"))
    style.configure("TLabel", background=BG, foreground=FG)
    style.configure("TButton", background=ALT, foreground=FG, padding=(10, 5))
    style.map("TButton",
              background=[("active", "#2E343B"), ("disabled", ALT)],
              foreground=[("disabled", FG_DIM)])
    style.configure("TEntry", fieldbackground=ALT, foreground=FG, insertcolor=FG)
    style.map("TEntry",
              fieldbackground=[("readonly", ALT), ("disabled", ALT)],
              foreground=[("disabled", FG_DIM)])

    q: "queue.Queue[dict]" = queue.Queue()
    session: list = [None]  # mutable holder

    # ---- top bar ----------------------------------------------------------
    top = ttk.Frame(root, padding=8)
    top.pack(fill="x")
    dot = tk.Canvas(top, width=16, height=16, highlightthickness=0)
    status_lbl = ttk.Label(top, text="IDLE — configure below and press START",
                           font=UI)
    counters = ttk.Label(top, text="pkts 0 · uniq 0 · 0.0s", font=MONO)
    dot.pack(side="left")
    status_lbl.pack(side="left", padx=(6, 0))
    counters.pack(side="right")

    def draw_dot(color):
        dot.delete("all")
        dot.create_oval(2, 2, 14, 14, fill=color, outline="")

    draw_dot("#8A929D")

    # ---- meter ------------------------------------------------------------
    meter = tk.Canvas(root, height=142, bg="#16181B", highlightthickness=0)
    meter.pack(fill="x", padx=10, pady=(2, 4))

    def draw_meter(rssi, dev_label):
        meter.delete("all")
        w = meter.winfo_width() or 900
        pad, track_top, track_h = 14, 40, 14
        track_w = w - 2 * pad
        meter.create_text(pad, 14, anchor="w", fill="#A8B1BC", font=MONO_S,
                          text="SIGNAL STRENGTH")
        if rssi is None:
            meter.create_text(pad, 62, anchor="w", fill="#79828D", font=MONO_S,
                              text="— dBm   (no LRB packets yet — start the beacon phone)")
        else:
            level = max(0.0, min(1.0, (rssi + 110) / 70.0))
            meter.create_rectangle(pad, track_top, pad + track_w,
                                   track_top + track_h, fill="#2A2E33", outline="")
            fill_w = max(2, int(track_w * level))
            meter.create_rectangle(pad, track_top, pad + fill_w,
                                   track_top + track_h, fill=zone_color(rssi),
                                   outline="")
            for dbm, tag in ((SILICON_FLOOR_1M, "1M floor"),
                             (SILICON_FLOOR_S8, "S8 floor")):
                x = pad + track_w * ((dbm + 110) / 70.0)
                meter.create_line(x, track_top - 4, x, track_top + track_h + 4,
                                  fill="#8A929D")
                meter.create_text(x + 3, track_top + track_h + 10, anchor="w",
                                  fill="#79828D", font=MONO_S, text=tag)
            meter.create_text(w - pad, 16, anchor="e", fill="#E7EAEE", font=MONO,
                              text=f"{rssi} dBm")
        # zone legend — same decoder ring as the Android MeterView
        legend = [("#2E7D32", "excellent ≥-60"), ("#1976D2", "good ≥-75"),
                  ("#F9A825", "degraded ≥-85"), ("#EF6C00", "1M edge ≥-96"),
                  ("#C62828", "S8-only")]
        lx = pad
        for col, lab in legend:
            meter.create_rectangle(lx, 92, lx + 6, 99, fill=col, outline="")
            lx += 9
            meter.create_text(lx, 95, anchor="w", fill="#79828D", font=MONO_S, text=lab)
            lx += 7 * len(lab) + 12
        meter.create_text(pad, 118, anchor="w", fill="#79828D", font=MONO_S,
                          text=dev_label)

    draw_meter(None, "strongest unique device shown · floors: nRF52840-class −96 (1M) / −103 (S8)")

    # ---- live RSSI chart (unique packets, colored per PHY) -----------------
    chart = tk.Canvas(root, height=120, bg="#16181B", highlightthickness=0)
    chart.pack(fill="x", padx=10, pady=(0, 4))
    rssi_hist = []   # uniq packets only: (rssi, phy)
    RSSI_MIN, RSSI_MAX = -127.0, -40.0

    def draw_chart():
        chart.delete("all")
        w = chart.winfo_width() or 1000
        h = chart.winfo_height() or 120
        pad = 14
        top, bottom = 16, h - 18
        vspan = RSSI_MAX - RSSI_MIN

        def y_of(rssi):
            return top + (RSSI_MAX - rssi) * (bottom - top) / vspan

        for i in range(5):
            y = top + (bottom - top) * i / 4
            chart.create_line(pad, y, w - pad, y, fill="#2A2E33")
        for dbm, tag in ((SILICON_FLOOR_1M, "1M floor -96"),
                         (SILICON_FLOOR_S8, "S8 floor -103")):
            y = y_of(dbm)
            chart.create_line(pad, y, w - pad, y, fill="#55888888", dash=(4, 4))
            chart.create_text(w - pad, y - 8, anchor="e", fill="#79828D",
                              font=MONO_S, text=tag)
        chart.create_text(pad, 4, anchor="w", fill="#79828D", font=MONO_S,
                          text="RSSI dBm — unique packets")
        chart.create_rectangle(pad, h - 12, pad + 7, h - 5, fill=PHY_1M_COLOR, outline="")
        chart.create_text(pad + 10, h - 8, anchor="w", fill="#79828D", font=MONO_S, text="1M")
        chart.create_rectangle(pad + 34, h - 12, pad + 41, h - 5, fill=PHY_CODED_COLOR, outline="")
        chart.create_text(pad + 44, h - 8, anchor="w", fill="#79828D", font=MONO_S, text="CODED")
        chart.create_text(pad + 110, h - 8, anchor="w", fill="#79828D", font=MONO_S,
                          text=f"n={len(rssi_hist)}")
        if len(rssi_hist) >= 2:
            n = len(rssi_hist)
            x_step = (w - 2 * pad) / max(n - 1, 1)

            def flush(pts, phy):
                if len(pts) >= 2:
                    chart.create_line(*pts, width=2, smooth=True,
                                      fill=(PHY_CODED_COLOR if phy >= 2 else PHY_1M_COLOR))

            prev_phy = rssi_hist[0][1]
            pts = []
            for i, (rssi, phy) in enumerate(rssi_hist):
                x, y = pad + i * x_step, y_of(rssi)
                if phy != prev_phy:
                    flush(pts, prev_phy)
                    pts = [(x, y)]
                    prev_phy = phy
                else:
                    pts.append((x, y))
            flush(pts, prev_phy)
            lx, ly = pad + (n - 1) * x_step, y_of(rssi_hist[-1][0])
            chart.create_oval(lx - 3, ly - 3, lx + 3, ly + 3,
                              fill=(PHY_CODED_COLOR if rssi_hist[-1][1] >= 2 else PHY_1M_COLOR),
                              outline="")

    draw_chart()

    # ---- devices + log ----------------------------------------------------
    body = ttk.Frame(root)
    body.pack(fill="both", expand=True, padx=10, pady=4)
    dev_frame = ttk.LabelFrame(body, text=" DEVICES (by RSSI) ", padding=4)
    dev_frame.pack(side="left", fill="y")
    dev_text = tk.Text(dev_frame, width=44, height=18, font=MONO_S,
                       bg="#16181B", fg="#E7EAEE", insertbackground="#E7EAEE")
    dev_text.pack(fill="both", expand=True)

    log_frame = ttk.LabelFrame(body, text=" PACKET LOG (green=unique, gray=duplicate) ", padding=4)
    log_frame.pack(side="left", fill="both", expand=True, padx=(6, 0))
    log_text = tk.Text(log_frame, font=MONO_S, bg="#16181B", fg="#E7EAEE",
                       insertbackground="#E7EAEE")
    log_text.pack(fill="both", expand=True)
    log_text.tag_configure("uniq", foreground="#66BB6A")
    log_text.tag_configure("dup", foreground="#79828D")
    log_text.tag_configure("err", foreground="#EF5350")

    # ---- settings ---------------------------------------------------------
    settings = ttk.LabelFrame(root, text=" EXPERIMENT DESIGN ", padding=6)
    settings.pack(fill="x", padx=10, pady=4)
    fields = [
        ("duration s", "600"), ("outdir", ""), ("station lat", ""),
        ("station lon", ""), ("station alt m", ""), ("min RSSI", "-127"),
        ("PL0 dB @1m", "60"), ("path-loss n", "2.6"), ("note", ""),
    ]
    entries = {}
    for i, (label, default) in enumerate(fields):
        r, c = divmod(i, 3)
        ttk.Label(settings, text=label, font=UI).grid(row=r * 2, column=c,
                                                     sticky="w", padx=6)
        e = ttk.Entry(settings, width=18, font=MONO_S)
        e.insert(0, default)
        e.grid(row=r * 2 + 1, column=c, sticky="ew", padx=6, pady=(0, 4))
        entries[label] = e
    for c in range(3):
        settings.columnconfigure(c, weight=1)

    # ---- buttons ----------------------------------------------------------
    btns = ttk.Frame(root, padding=8)
    btns.pack(fill="x")
    summary = ttk.Label(btns, text="", font=MONO_S)

    def get_float(label):
        try:
            v = entries[label].get().strip()
            return float(v) if v else None
        except ValueError:
            return None

    def get_int(label, default):
        try:
            v = entries[label].get().strip()
            return int(float(v)) if v else default
        except ValueError:
            return default

    def on_start():
        if session[0] is not None and session[0].thread.is_alive():
            return
        outdir = entries["outdir"].get().strip() or \
            datetime.now(timezone.utc).strftime("lrb_win_%Y%m%d_%H%M%S")
        os.makedirs(outdir, exist_ok=True)
        pl0 = get_float("PL0 dB @1m")
        n = get_float("path-loss n")
        if pl0 is not None and pl0 <= 0:
            summary.config(text="PL0 must be > 0 dB"); return
        if n is not None and n <= 0:
            summary.config(text="path-loss n must be > 0"); return
        s = ScanSession(
            outdir=outdir,
            duration_s=max(10, get_int("duration s", 600)),
            station_lat=get_float("station lat"),
            station_lon=get_float("station lon"),
            station_alt=get_float("station alt m"),
            min_rssi=get_int("min RSSI", -127),
            pl0_db=pl0 if pl0 is not None else 60.0,
            pl_model_n=n if n is not None else 2.6,
            note=entries["note"].get().strip(),
            events=q)
        session[0] = s
        s.start()
        status_lbl.config(text=f"LISTENING → {outdir}")
        draw_dot("#2E7D32")
        summary.config(text="")

    def on_stop():
        if session[0] is not None:
            session[0].stop()
            status_lbl.config(text="STOPPING…")

    ttk.Button(btns, text="START SCAN", command=on_start).pack(side="left")
    ttk.Button(btns, text="STOP", command=on_stop).pack(side="left", padx=6)
    summary.pack(side="left", padx=12)

    # ---- UI pump ----------------------------------------------------------
    def poll():
        try:
            while True:
                ev = q.get_nowait()
                if ev["type"] == "packet":
                    d = "" if ev["dist"] is None else f"{ev['dist']:.0f} m"
                    msg = f" · “{ev['message']}”" if ev["message"] else ""
                    tag = "dup" if ev["dup"] else "uniq"
                    log_text.insert("end", f"[{ev['mono_ms']/1000:7.1f}s] "
                        f"dev={ev['dev'][:8]} seq={ev['seq']:>5} "
                        f"rssi={ev['rssi']:>4} dBm phy={PHY_NAMES[ev['phy']]:<9} "
                        f"mode={MODE_NAMES[ev['mode']]:<10} d={d}{msg}"
                        f"{' (dup)' if ev['dup'] else ''}\n", tag)
                    if log_text.index("end-1c").split(".")[0] != "0":
                        lines = int(log_text.index("end-1c").split(".")[0])
                        if lines > 400:
                            log_text.delete("1.0", f"{lines-400}.0")
                    log_text.see("end")
                    best = max(session[0].devices.values(), key=lambda v: v["rssi"]) \
                        if session[0] and session[0].devices else None
                    if best:
                        lbl = (f"strongest: {best['rssi']} dBm · "
                               f"{PHY_NAMES[best['phy']]} · "
                               f"{'' if best['distance'] is None else format(best['distance'], '.0f') + ' m (' + best['method'] + ')'}"
                               f" · batt {best['batt']}%")
                        draw_meter(best["rssi"], lbl)
                    if not ev["dup"]:
                        rssi_hist.append((ev["rssi"], ev["phy"]))
                        if len(rssi_hist) > 240:
                            del rssi_hist[:len(rssi_hist) - 240]
                        draw_chart()
                    prr = (session[0].n_unique / session[0].n_rows) if session[0].n_rows else 0.0
                    counters.config(text=f"pkts {session[0].n_rows} · uniq {session[0].n_unique} "
                                    f"· PRR {prr:.2f} · {(time.monotonic()-session[0].t_start):.1f}s")
                elif ev["type"] == "error":
                    log_text.insert("end", f"ERROR: {ev['msg']}\n", "err")
                    log_text.see("end")
                    status_lbl.config(text="ERROR — see log")
                    draw_dot("#C62828")
                elif ev["type"] == "done":
                    status_lbl.config(text="IDLE")
                    draw_dot("#8A929D")
                    summary.config(text=f"done: {ev['rows']} rows, "
                                   f"{ev['unique']} unique → {ev['outdir']} "
                                   f"(manifest.json + SHA-256)")
        except queue.Empty:
            pass
        except Exception as e:
            # the UI pump must never die: log the error and keep polling
            try:
                log_text.insert("end", f"UI error: {e}\n", "err")
                log_text.see("end")
            except Exception:
                pass
        root.after(150, poll)

    poll()
    root.protocol("WM_DELETE_WINDOW", root.destroy)
    root.mainloop()


# ----------------------------------------------------------------------------
# CLI + selftest
# ----------------------------------------------------------------------------

def selftest():
    """Wire-format proof without BLE or Tk: a round-trip through the canonical
    codec (same shared vectors as the Kotlin unit tests) plus a CRC tamper-
    rejection check. Runs the full lrb_payload selftest as the first gate."""
    import lrb_payload
    from lrb_payload import build, parse, PHY_CODED_S8, MODE_SOS

    ok = lrb_payload.selftest()

    frame = dict(device_id=bytes.fromhex("0102030405060708"), seq=7,
                 battery_pct=50, lat=12.9716, lon=77.5946, alt_m=920,
                 speed_kmh=0, heading_deg=90.0, gps_age_s=1,
                 ts_unix_s=1765500000, message="SELFTEST",
                 phy=PHY_CODED_S8, mode=MODE_SOS, gps_valid=True,
                 encrypted=False, interval_idx=4)
    built = bytearray(build(frame))
    f = parse(bytes(built))
    roundtrip_ok = f is not None and f["seq"] == 7 and f["message"] == "SELFTEST"
    print("round-trip parse:", "OK" if roundtrip_ok else "FAILED")
    built[-1] ^= 0x01
    tamper_ok = parse(bytes(built)) is None
    print("tamper rejection (CRC-16):", "OK" if tamper_ok else "FAILED")
    ok = ok and roundtrip_ok and tamper_ok
    print("lrb_station selftest:", "OK" if ok else "FAILED")
    return 0 if ok else 1


def main(argv=None):
    ap = argparse.ArgumentParser(description="LRB Ground Station (GUI by default)")
    ap.add_argument("--console", action="store_true",
                    help="headless console logger (delegates to lrb_logger)")
    ap.add_argument("--selftest", action="store_true")
    ap.add_argument("--duration", type=int, default=600)
    ap.add_argument("--outdir", default=None)
    ap.add_argument("--station-lat", type=float, default=None)
    ap.add_argument("--station-lon", type=float, default=None)
    ap.add_argument("--station-alt", type=float, default=None)
    ap.add_argument("--note", default="")
    ap.add_argument("--min-rssi", type=int, default=-127)
    args = ap.parse_args(argv)
    if args.selftest:
        return selftest()
    if args.console:
        import lrb_logger
        sys.argv = ["lrb_logger.py", "--duration", str(args.duration)]
        if args.outdir:
            sys.argv += ["--outdir", args.outdir]
        if args.station_lat is not None:
            sys.argv += ["--station-lat", str(args.station_lat)]
        if args.station_lon is not None:
            sys.argv += ["--station-lon", str(args.station_lon)]
        if args.station_alt is not None:
            sys.argv += ["--station-alt", str(args.station_alt)]
        if args.note:
            sys.argv += ["--note", args.note]
        sys.argv += ["--min-rssi", str(args.min_rssi)]
        lrb_logger.main()
        return 0
    run_gui()
    return 0


if __name__ == "__main__":
    sys.exit(main())
