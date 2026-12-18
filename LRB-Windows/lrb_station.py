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
from collections import deque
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
        'LISTENING' on a dead worker, and _finalize always runs. Transient
        BLE stack faults (adapter hiccup, race at session start) retry up to
        3 times before giving up; already-logged rows are never truncated."""
        self._write_header()
        attempts = 3
        for i in range(attempts):
            try:
                self._run_inner()
                if not self.stop_flag.is_set() and self.n_rows == 0:
                    # honest zero-packet verdict: the scanner RAN and heard
                    # nothing — very different from a crashed worker, and the
                    # field run of 2026-12-18 proved users cannot tell them
                    # apart from a silent GUI.
                    self.events.put({"type": "error",
                                     "msg": "scan finished: NO LRB packets heard "
                                            "(scanner healthy) — sender off / out of "
                                            "range / wrong PHY for this radio?"})
                break
            except Exception as e:
                if self.stop_flag.is_set() or i == attempts - 1:
                    self.events.put({"type": "error", "msg": f"session: {e}"})
                else:
                    self.events.put({"type": "error",
                                     "msg": f"scan retry {i + 1}/{attempts} after: {e}"})
                    time.sleep(2.0)
            finally:
                if i == attempts - 1:
                    try:
                        self._finalize()
                    except Exception as e:
                        self.events.put({"type": "error", "msg": f"finalize: {e}"})

    def _write_header(self):
        with open(self.csv_path, "w", newline="") as f:
            csv.writer(f).writerow(SCAN_HEADER.split(","))

    def _run_inner(self):
        try:
            from bleak import BleakScanner
        except ImportError:
            self.events.put({"type": "error",
                             "msg": "bleak is required: pip install bleak"})
            return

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
            "app_version": "1.2.0",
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

    root = tk.Tk()
    root.title("LRB Ground Station — long-range beacon research instrument")
    root.geometry("1000x820")
    root.minsize(700, 520)
    # Instrument dark theme — the same tokens as the Android app and paper
    # figures, so the ground station reads as the same instrument family.
    BG, ALT, FG, DIM, ACCENT = "#101214", "#1A1D21", "#E7EAEE", "#A8B1BC", "#EE7733"
    root.configure(bg=BG)
    style = ttk.Style(root)
    style.theme_use("clam")
    style.configure(".", background=BG, foreground=FG, fieldbackground=ALT,
                    bordercolor=ALT, lightcolor=ALT, darkcolor=ALT, troughcolor=ALT)
    style.configure("TFrame", background=BG)
    style.configure("TLabel", background=BG, foreground=FG)
    style.configure("TLabelframe", background=BG, foreground=DIM, bordercolor=ALT)
    style.configure("TLabelframe.Label", background=BG, foreground=ACCENT,
                    font=("Segoe UI", 9, "bold"))
    style.configure("TButton", background=ALT, foreground=FG, padding=(10, 5))
    style.map("TButton", background=[("active", "#2E343B")])
    style.configure("TEntry", fieldbackground=ALT, foreground=FG, insertcolor=FG)

    q: "queue.Queue[dict]" = queue.Queue()
    session: list = [None]  # mutable holder

    # ---- scrollable host: every control stays reachable on short screens --
    # The whole instrument page lives in a vertical-scroll canvas. The wheel
    # scrolls the page everywhere except native-scroll widgets (packet log,
    # device table, entries), which keep their own behavior.
    host = tk.Canvas(root, bg=BG, highlightthickness=0, yscrollincrement=40)
    vsb = ttk.Scrollbar(root, orient="vertical", command=host.yview)
    host.configure(yscrollcommand=vsb.set)
    vsb.pack(side="right", fill="y")
    host.pack(side="left", fill="both", expand=True)
    page = ttk.Frame(host)
    page_win = host.create_window(0, 0, anchor="nw", window=page)
    page.bind("<Configure>",
              lambda e: host.configure(scrollregion=host.bbox("all")))
    host.bind("<Configure>",
              lambda e: host.itemconfigure(page_win, width=e.width))

    def _on_wheel(e):
        # native scroll owners keep their own wheel behavior
        if isinstance(e.widget, (tk.Text, tk.Entry, tk.Spinbox, tk.Listbox)) \
                or isinstance(e.widget, ttk.Entry):
            return
        if getattr(e, "num", None) == 4:
            host.yview_scroll(-1, "units")
        elif getattr(e, "num", None) == 5:
            host.yview_scroll(1, "units")
        elif getattr(e, "delta", 0):
            host.yview_scroll(-1 if e.delta > 0 else 1, "units")

    root.bind_all("<MouseWheel>", _on_wheel, add=True)   # Windows/macOS
    root.bind_all("<Button-4>", _on_wheel, add=True)     # X11 wheel up
    root.bind_all("<Button-5>", _on_wheel, add=True)     # X11 wheel down

    # ---- top bar ----------------------------------------------------------
    top = ttk.Frame(page, padding=(8, 8, 8, 0))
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
    meter = tk.Canvas(page, height=118, bg="#16181B", highlightthickness=0)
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
        meter.create_text(pad, 100, anchor="w", fill="#79828D", font=MONO_S,
                          text=dev_label)

    draw_meter(None, "strongest unique device shown · floors: nRF52840-class −96 (1M) / −103 (S8)")

    # ---- live link view (one dot = one real received packet) ---------------
    link = tk.Canvas(page, height=84, bg="#101214", highlightthickness=0)
    link.pack(fill="x", padx=10, pady=(0, 2))
    PHY_DOT = {0: "#0077BB", 1: "#3C9EEA", 2: "#EE7733", 3: "#EE7733"}

    def draw_link_static():
        link.delete("static")
        w = link.winfo_width() or 900
        link.create_text(12, 12, anchor="w", fill="#A8B1BC", font=MONO_S,
                         text="LIVE LINK — one dot = one real received packet · "
                              "gray = duplicate", tags="static")
        midy = 54
        link.create_rectangle(18, midy - 20, 46, midy + 20, outline="#79828D",
                              width=2, tags="static")
        link.create_text(32, midy + 32, text="beacon (field)", fill="#79828D",
                         font=MONO_S, tags="static")
        for x in range(52, w - 60, 14):
            link.create_line(x, midy, x + 7, midy, fill="#3A4046", tags="static")
        link.create_rectangle(w - 56, midy - 22, w - 20, midy + 22, outline="#EE7733",
                              width=2, tags="static")
        link.create_text(w - 38, midy + 34, text="RX (this station)", fill="#A8B1BC",
                         font=MONO_S, tags="static")

    link.bind("<Configure>", lambda e: draw_link_static())
    draw_link_static()

    flying = []  # [item_id, x, y, target_x]

    def spawn_packet_dot(phy, dup):
        color = "#79828D" if dup else PHY_DOT.get(phy, "#8A929D")
        w = link.winfo_width() or 900
        x0, y0 = 52 + (w - 118) * 0.25, 40
        item = link.create_oval(x0, y0, x0 + 6, y0 + 6, fill=color, outline="")
        flying.append([item, x0, y0, w - 44])

    def animate_link():
        for f in list(flying):
            item, x, y, tx = f
            if x < tx - 6:
                x = min(tx, x + 7)
                link.coords(item, x, y, x + 6, y + 6)
                f[1] = x
            else:
                link.delete(item)
                flying.remove(f)
                b = link.create_oval(tx - 8, y - 8, tx + 14, y + 14,
                                     outline="#EE7733", width=2)
                link.after(450, lambda b=b: link.delete(b))
        link.after(33, animate_link)

    animate_link()

    # ---- live RSSI trace (science: signal over time, not just now) --------
    trace = tk.Canvas(page, height=150, bg="#101214", highlightthickness=0)
    trace.pack(fill="x", padx=10, pady=(2, 2))
    rssi_hist = deque(maxlen=600)  # (mono, rssi, phy, dup) — real packets only
    trace_last = [0.0]

    def draw_trace():
        trace.delete("all")
        w = trace.winfo_width() or 900
        h = 150
        left, right, top_y, bot_y = 46, w - 14, 18, h - 24
        now = time.monotonic()
        span, lo, hi = 120.0, -110, -50
        trace.create_text(12, 4, anchor="w", fill="#A8B1BC", font=MONO_S,
                          text="LIVE RSSI TRACE — last 120 s · one point = one "
                               "real packet · gray = duplicate")

        def xt(t):
            return left + (right - left) * max(0.0, (t - (now - span)) / span)

        def yd(dbm):
            return bot_y - (bot_y - top_y) * max(0.0, min(1.0, (dbm - lo) / (hi - lo)))

        for dbm in range(-110, -40, 10):
            y = yd(dbm)
            trace.create_line(left, y, right, y, fill="#2A2E33")
            trace.create_text(left - 4, y, anchor="e", fill="#79828D",
                              font=MONO_S, text=str(dbm))
        for dbm, tag in ((SILICON_FLOOR_1M, "1M floor −96"),
                         (SILICON_FLOOR_S8, "S8 floor −103")):
            y = yd(dbm)
            trace.create_line(left, y, right, y, fill="#8A929D", dash=(4, 3))
            trace.create_text(right - 2, y - 5, anchor="e", fill="#8A929D",
                              font=MONO_S, text=tag)
        for t, dbm, phy, dup in rssi_hist:
            if t < now - span:
                continue
            x, y = xt(t), yd(dbm)
            col = "#79828D" if dup else PHY_DOT.get(phy, "#8A929D")
            trace.create_oval(x - 2, y - 2, x + 2, y + 2, fill=col, outline="")
        if rssi_hist:
            trace.create_text(right, top_y - 2, anchor="e", fill="#E7EAEE",
                              font=MONO_S, text=f"last {rssi_hist[-1][1]} dBm")

    trace.bind("<Configure>", lambda e: draw_trace())

    last_pkt = [0.0]  # monotonic time of the last received packet (watchdog)

    # ---- devices + log ----------------------------------------------------
    body = ttk.Frame(page)
    body.pack(fill="x", padx=10, pady=4)
    dev_frame = ttk.LabelFrame(body, text=" DEVICES (by RSSI) ", padding=4)
    dev_frame.pack(side="left", fill="y")
    dev_text = tk.Text(dev_frame, width=44, height=20, font=MONO_S,
                       bg="#16181B", fg="#E7EAEE", insertbackground="#E7EAEE")
    dev_text.pack(fill="both", expand=True)

    log_frame = ttk.LabelFrame(body, text=" PACKET LOG (green=unique, gray=duplicate) ", padding=4)
    log_frame.pack(side="left", fill="both", expand=True, padx=(6, 0))
    log_text = tk.Text(log_frame, height=20, font=MONO_S, bg="#16181B", fg="#E7EAEE",
                       insertbackground="#E7EAEE")
    log_text.pack(fill="both", expand=True)
    log_text.tag_configure("uniq", foreground="#66BB6A")
    log_text.tag_configure("dup", foreground="#79828D")
    log_text.tag_configure("err", foreground="#EF5350")

    # ---- settings ---------------------------------------------------------
    # v1.2.0 de-clutter: beginners see only what they must touch (scan time).
    # Everything else (station GPS, RSSI floor, path-loss model, outdir) hides
    # behind SHOW ADVANCED — the same fields, one click away, zero clutter.
    settings = ttk.LabelFrame(page, text=" HOW TO USE THIS STATION ", padding=6)
    settings.pack(fill="x", padx=10, pady=4)
    ttk.Label(settings, font=UI, foreground=DIM, justify="left", anchor="w", text=(
        "1) On the phone: open LRB Beacon → tap RECEIVE or a QUICK START role.\n"
        "2) Here: set Scan time, press START SCAN — packets appear below instantly.\n"
        "3) No packets after ~90 s? The log will tell you exactly why (nothing\n"
        "   to hide): sender off, out of range, or a PHY this radio cannot hear."
    )).grid(row=0, column=0, columnspan=3, sticky="w", padx=4, pady=(0, 6))

    fields = [
        ("duration s", "600"), ("outdir", ""), ("station lat", ""),
        ("station lon", ""), ("station alt m", ""), ("min RSSI", "-127"),
        ("PL0 dB @1m", "60"), ("path-loss n", "2.6"), ("note", ""),
    ]
    adv_row = [1]  # row where advanced fields begin (mutable)

    ttk.Label(settings, text="Scan time (seconds)", font=UI).grid(
        row=1, column=0, sticky="w", padx=6)
    dur_entry = ttk.Entry(settings, width=18, font=MONO_S)
    dur_entry.insert(0, "600")
    dur_entry.grid(row=2, column=0, sticky="ew", padx=6, pady=(0, 4))
    note_entry = ttk.Entry(settings, width=40, font=MONO_S)
    ttk.Label(settings, text="Note (optional, saved into manifest)", font=UI).grid(
        row=1, column=1, columnspan=2, sticky="w", padx=6)
    note_entry.grid(row=2, column=1, columnspan=2, sticky="ew", padx=6, pady=(0, 4))

    adv_frame = ttk.Frame(settings)

    def toggle_advanced(open_=None):
        if open_ is None:
            open_ = not adv_frame.winfo_ismapped()
        if open_:
            adv_frame.grid()
        else:
            adv_frame.grid_remove()
        adv_btn.config(text="HIDE ADVANCED ▲" if adv_frame.winfo_ismapped()
                       else "SHOW ADVANCED ▼")

    adv_btn = ttk.Button(settings, text="SHOW ADVANCED ▼",
                         command=lambda: toggle_advanced())
    adv_btn.grid(row=3, column=0, sticky="w", padx=6, pady=(2, 4))

    adv_frame.grid(row=4, column=0, columnspan=3, sticky="ew", padx=4)
    adv_frame.grid_remove()  # collapsed by default — de-cluttered first run

    entries = {"duration s": dur_entry, "note": note_entry}
    adv_fields = [
        ("outdir", ""), ("station lat", ""), ("station lon", ""),
        ("station alt m", ""), ("min RSSI", "-127"),
        ("PL0 dB @1m", "60"), ("path-loss n", "2.6"),
    ]
    for i, (label, default) in enumerate(adv_fields):
        r, c = divmod(i, 4)
        ttk.Label(adv_frame, text=label, font=UI).grid(row=r * 2, column=c,
                                                       sticky="w", padx=6)
        e = ttk.Entry(adv_frame, width=14, font=MONO_S)
        e.insert(0, default)
        e.grid(row=r * 2 + 1, column=c, sticky="ew", padx=6, pady=(0, 4))
        entries[label] = e
    for c in range(4):
        adv_frame.columnconfigure(c, weight=1)
    for c in range(3):
        settings.columnconfigure(c, weight=1)

    # ---- buttons ----------------------------------------------------------
    btns = ttk.Frame(page, padding=8)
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
        last_pkt[0] = time.monotonic()
        s.start()
        status_lbl.config(text=f"LISTENING → {outdir}")
        draw_dot("#2E7D32")
        summary.config(text="")
        # v1.2.0: START also brings the EXPERIMENT DESIGN panel into view —
        # on short screens the settings sit below the fold, and users kept
        # starting sessions without ever seeing them.
        root.after(120, lambda: host.yview_moveto(1.0))

    def on_stop():
        if session[0] is not None:
            session[0].stop()
            status_lbl.config(text="STOPPING…")

    # Big, unmistakable primary actions — the field feedback was "too complex
    # to use"; a beginner must find START in under a second.
    style.configure("LRB.TButton", font=("Segoe UI", 12, "bold"),
                    padding=(18, 8))
    start_btn = ttk.Button(btns, text="▶  START SCAN", style="LRB.TButton",
                            command=on_start)
    start_btn.pack(side="left")
    stop_btn = ttk.Button(btns, text="■  STOP", style="LRB.TButton",
                          command=on_stop)
    stop_btn.pack(side="left", padx=8)
    summary.pack(side="left", padx=12)

    # ---- UI pump ----------------------------------------------------------
    def poll():
        # live RSSI trace redraw (throttled) — signal over time, not just now
        if time.monotonic() - trace_last[0] > 0.3:
            trace_last[0] = time.monotonic()
            draw_trace()
        # live silence-age readout: between packets the counter line must keep
        # moving and show the silence age *before* it reaches the 90 s watchdog
        # threshold, so a dying link is seen as it happens, not after
        if session[0] is not None and last_pkt[0] and \
                session[0].thread.is_alive():
            age = time.monotonic() - last_pkt[0]
            rate = sum(1 for hp in rssi_hist if hp[0] > time.monotonic() - 60.0)
            base = (f"pkts {session[0].n_rows} · uniq {session[0].n_unique} · "
                    f"{rate} pkt/min · ")
            if age > 90:
                counters.config(text=base + f"SILENCE {age:.0f}s — "
                                             "watchdog armed",
                                foreground="#EF5350")
            elif age > 45:
                counters.config(text=base + f"last packet {age:.0f}s ago",
                                foreground="#EE7733")
            else:
                counters.config(text=base +
                                f"{(time.monotonic()-session[0].t_start):.1f}s",
                                foreground="#E7EAEE")
        # no-packet watchdog: a session that hears silence for 90 s is almost
        # always a beacon-side fault (TX stalled / out of range / wrong PHY) —
        # surface it in the log instead of sitting quietly
        if session[0] is not None and last_pkt[0] and \
                time.monotonic() - last_pkt[0] > 90:
            log_text.insert("end",
                "  !! no packets for 90s — beacon silent? check TX phone, PHY, range\n",
                "err")
            log_text.see("end")
            last_pkt[0] = time.monotonic()
            counters.config(foreground="#E7EAEE")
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
                    counters.config(text=f"pkts {session[0].n_rows} · "
                                    f"uniq {session[0].n_unique} · "
                                    f"{(time.monotonic()-session[0].t_start):.1f}s",
                                    foreground="#E7EAEE")
                    spawn_packet_dot(ev["phy"], ev["dup"])
                    rssi_hist.append((time.monotonic(), ev["rssi"],
                                      ev["phy"], ev["dup"]))
                    last_pkt[0] = time.monotonic()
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
