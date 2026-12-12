#!/usr/bin/env python3
"""LRB paper figures — matplotlib (academic-paper route), palette per charts skill."""
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import matplotlib.patches as mp
from matplotlib.patches import FancyArrowPatch, FancyBboxPatch
import numpy as np, os

plt.rcParams.update({"font.size": 11, "axes.spines.top": False, "axes.spines.right": False,
                     "axes.edgecolor": "#243447", "text.color": "#243447",
                     "axes.labelcolor": "#243447", "xtick.color": "#243447", "ytick.color": "#243447"})
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "charts")
os.makedirs(OUT, exist_ok=True)
C = {"1M": "#0077BB", "S2": "#009988", "S8": "#EE7733", "gray": "#D1D5DB", "accent": "#4C6EF5"}

def save(fig, name):
    p = os.path.join(OUT, name)
    fig.savefig(p, dpi=200, facecolor="white")
    plt.close(fig)
    print("saved", p)

# ---- F1: RSSI vs distance model + sensitivity thresholds -------------------
def f1():
    d = np.logspace(0.1, 3.4, 400)
    fig, ax = plt.subplots(figsize=(8, 5), constrained_layout=True)
    for phy, sens, col in (("LE 1M", -96, C["1M"]), ("Coded S=8", -103, C["S8"])):
        for n, ls in ((2.0, "-"), (3.0, "--")):
            rssi = 4.0 - 60.0 - 10 * n * np.log10(d)
            ax.plot(d, rssi, ls, color=col, lw=2,
                    label=f"{phy}, n={n}" if ls == "-" else None)
        ax.axhline(sens, color=col, lw=1, alpha=0.35, ls=":")
        ax.text(1.15, sens + 1.2, f"{phy} sensitivity {sens} dBm", fontsize=9, color=col)
    ax.set_xscale("log"); ax.set_xlabel("Distance (m)"); ax.set_ylabel("Predicted RSSI (dBm)")
    ax.set_title("Log-distance model (PL0=60 dB, +4 dBm TX): shaded band n=2.0\u20133.0")
    ax.set_ylim(-130, -45); ax.grid(alpha=0.15)
    ax.legend(loc="lower left", frameon=False)
    save(fig, "f1_detection_range.png")

# ---- F2: airtime vs payload -------------------------------------------------
def airtime(phy, pdu):
    if phy == "1M": return 64 + 8 * pdu
    if phy == "S2": return 382 + 16 * (pdu + 3)
    return 400 + 64 * (pdu + 3)

def f2():
    pdu = np.arange(2, 90)
    fig, ax = plt.subplots(figsize=(8, 5), constrained_layout=True)
    for phy, col in (("LE 1M", C["1M"]), ("Coded S=2", C["S2"]), ("Coded S=8", C["S8"])):
        ax.plot(pdu + 5, airtime(phy, pdu) / 1000.0, color=col, lw=2, label=phy)
    ax.axvline(27 + 8, color="#9CA3AF", lw=1, ls=":")
    ax.annotate("legacy 27 B frame", (35, 0.9), fontsize=9, color="#6B7280")
    ax.set_xlabel("PDU length (octets)"); ax.set_ylabel("Air time (ms)")
    ax.set_title("LE packet air time by PHY (Bluetooth Core Spec 6.1 Vol 6 Part B)")
    ax.grid(alpha=0.15); ax.legend(frameon=False)
    save(fig, "f2_airtime.png")

# ---- F3: beacon runtime vs interval -----------------------------------------
def f3():
    t = np.array([100, 200, 500, 1000, 2000, 5000, 10000, 15000, 30000, 60000]) / 1000.0
    air = 400 + 64 * (89 + 3)  # extended 79-B payload, S=8 -> ms-ish µs
    fig, ax = plt.subplots(figsize=(8, 5), constrained_layout=True)
    for cap, col in ((150, C["1M"]), (250, C["S8"])):
        runtime = cap / ((air / 1000.0 / (t * 1000) * 80) + 3)  # hours
        ax.plot(t, runtime, "-o", ms=4, color=col, lw=2, label=f"reserve {cap} mAh")
    ax.set_xscale("log"); ax.set_yscale("log")
    ax.set_xlabel("Beacon interval (s)"); ax.set_ylabel("Projected runtime (hours)")
    ax.set_title("SOS beacon runtime on emergency reserve (S=8, I_tx=80 mA, I_base=3 mA)")
    ax.grid(alpha=0.15, which="both"); ax.legend(frameon=False)
    save(fig, "f3_battery_runtime.png")

# ---- F4: architecture diagram ------------------------------------------------
def f4():
    fig, ax = plt.subplots(figsize=(9.5, 6.5), constrained_layout=True)
    ax.set_xlim(0, 10); ax.set_ylim(0, 10); ax.axis("off")
    def box(x, y, w, h, txt, fc="#EFF6FF", ec="#4C6EF5", fs=10):
        ax.add_patch(FancyBboxPatch((x, y), w, h, boxstyle="round,pad=0.12",
                     fc=fc, ec=ec, lw=1.6))
        ax.text(x + w / 2, y + h / 2, txt, ha="center", va="center", fontsize=fs)
    def arrow(a, b, col="#64748B", ls="-"):
        ax.add_patch(FancyArrowPatch(a, b, arrowstyle="-|>", mutation_scale=14,
                     color=col, lw=1.6, linestyle=ls))
    box(0.3, 6.8, 2.7, 2.2, "STRANDED PHONE\nTX engine\nExt Adv 1M / Coded\n27\u201379 B frame\nGPS+batt+seq+SOS", "#FEF3C7", "#D97706")
    box(4.0, 8.4, 2.6, 1.2, "2.4 GHz air\nLE 1M | Coded S=2/S=8", "#F1F5F9", "#64748B", 9)
    box(7.2, 6.8, 2.5, 2.2, "RESCUER PHONE\nRX engine\ndual-PHY scan\nPRR+RSSI+dist\nrelay via cellular", "#EFF6FF", "#4C6EF5")
    box(0.3, 2.6, 2.7, 2.2, "WINDOWS LAPTOP\nbleak logger CSV\nWinRT publisher\n(1M only \u2264 23H2)", "#F5F3FF", "#7C3AED")
    box(4.0, 2.6, 2.6, 2.2, "nRF Sniffer /\nSniffle + Wireshark\nPHY ground truth\n(S=2 vs S=8)", "#F8FAFC", "#64748B")
    box(7.2, 2.6, 2.5, 2.2, "ANALYSIS TOOLKIT\nPRR+Wilson CI\npath-loss regression\nbattery drain", "#F0FDF4", "#059669")
    box(3.7, 0.3, 3.2, 1.2, "Cloud / SAR coordination\n(encrypted device ID + GPS)", "#F8FAFC", "#9CA3AF", 9)
    arrow((3.0, 7.9), (4.0, 8.9)); arrow((6.6, 8.9), (7.6, 7.9))
    arrow((3.0, 7.4), (1.6, 4.8)); arrow((6.6, 7.4), (8.4, 4.8))
    arrow((3.0, 3.7), (4.0, 3.7), ls="--"); arrow((6.6, 3.7), (7.2, 3.7))
    arrow((8.4, 4.8), (8.4, 1.5)); arrow((5.3, 1.5), (8.4, 1.5))
    ax.set_title("LRB system architecture (asymmetric roles)", fontsize=13)
    save(fig, "f4_architecture.png")

# ---- F5: payload byte map -----------------------------------------------------
def f5():
    fig, ax = plt.subplots(figsize=(10, 5.4), constrained_layout=True)
    ax.set_xlim(0, 34); ax.set_ylim(0, 10); ax.axis("off")
    legacy = [("magic 2B", 2), ("ver/phy/mode", 1), ("flags", 1), ("device ID", 8),
              ("seq 2B", 2), ("batt", 1), ("lat i32", 4), ("lon i32", 4),
              ("alt i16", 2), ("speed", 1), ("CRC-8", 1)]
    x = 0.2
    for name, w in legacy:
        ax.add_patch(mp.Rectangle((x, 6), w, 1.6, fc="#EFF6FF", ec="#4C6EF5", lw=1.2))
        ax.text(x + w / 2, 6.8, name, ha="center", va="center", fontsize=8.5)
        ax.text(x + w / 2, 5.7, f"off {int(x)}", ha="center", fontsize=7, color="#6B7280")
        x += w
    ax.text(0.2, 8.2, "Legacy frame \u2014 27 B (fits 31-octet legacy adv minus AD header)", fontsize=11)
    ext = legacy[:-1] + [("heading", 1), ("gps age 2B", 2), ("unix 4B", 4), ("msg len", 1), ("msg \u2264 40B", 12), ("CRC-16", 2)]
    x = 0.2
    for name, w in ext:
        ax.add_patch(mp.Rectangle((x, 1.5), w, 1.6, fc="#FEF3C7", ec="#D97706", lw=1.2))
        ax.text(x + w / 2, 2.3, name, ha="center", va="center", fontsize=8.5)
        ax.text(x + w / 2, 1.2, f"off {int(x)}", ha="center", fontsize=7, color="#6B7280")
        x += w
    ax.text(0.2, 3.7, "Extended frame \u2014 36\u201376 B (LE Extended Advertising, \u2264 254 B usable)", fontsize=11)
    ax.text(0.2, 9.4, "flags: b0 GPS_VALID | b1 ENC | b2 BATT_CRIT | b3..b6 interval_idx  \u2022  "
                     "phy nibble: 0=1M 1=2M 2=S2 3=S8", fontsize=9, color="#6B7280")
    ax.set_title("LRB over-the-air payload (company ID 0xFFFF, big-endian)", fontsize=13)
    save(fig, "f5_payload_map.png")

# ---- F6: metrics taxonomy ------------------------------------------------------
def f6():
    cats = [
        ("PHY layer", "RSSI, TX power (setting + reported), claimed vs received PHY,\nair time, duty cycle, payload length, CRC status"),
        ("MAC / link", "seq, dup rate, PRR + Wilson CI, expected vs seen (interval),\nseq-gap losses, first/last seen, per-sender stats"),
        ("Positioning", "lat/lon/alt, speed, heading, fix accuracy (68%), GPS age,\nsats used/view, C/N0 avg, NMEA HDOP, Haversine distance"),
        ("Power", "battery %, mV, fuel-gauge \u00b5Ah counter, \u00b5A current,\ncharging state, projected reserve runtime"),
        ("Compute / thermals", "CPU % (/proc/stat fallback null), app PSS, avail/total mem,\nthermal status 0\u20136, doze, power-save, screen, wake lock"),
        ("Device / caps", "model, SoC, Android/API, LE-ExtAdv, Coded, 2M, periodic,\nmulti-adv, offload filter/batch, leMaxAdvLen"),
        ("Environment", "site, terrain class, antenna height, temperature, humidity,\nwind, sky, weather, operators"),
        ("Experiment", "session/run IDs, markers + GPS, configs, model params\n(PL0, n), SHA-256 per file, UTC timestamps"),
        ("Security", "device_id, ENC flag, AES-GCM mode (optional), key id,\nCRC-8 / CRC-16 integrity"),
    ]
    fig, ax = plt.subplots(figsize=(10.5, 7.5), constrained_layout=True)
    ax.set_xlim(0, 10); ax.set_ylim(0, 10); ax.axis("off")
    ax.add_patch(mp.Circle((5, 5.6), 0.75, fc="#4C6EF5", ec="none"))
    ax.text(5, 5.6, "LRB\nMETRICS", ha="center", va="center", color="white", fontsize=11, weight="bold")
    cols = ["#EFF6FF", "#F0FDF4", "#FFF7ED", "#F5F3FF", "#F8FAFC", "#EFF6FF", "#F0FDF4", "#FFF7ED", "#F5F3FF"]
    pos = [(0.3, 8.6), (3.0, 9.0), (6.0, 9.0), (8.2, 8.6), (8.4, 5.8),
           (8.2, 2.6), (5.6, 1.0), (2.6, 1.0), (0.2, 4.6)]
    for (name, txt), (x, y), fc in zip(cats, pos, cols):
        ax.add_patch(FancyBboxPatch((x, y), 1.9, 1.5, boxstyle="round,pad=0.1", fc=fc, ec="#94A3B8", lw=1.2))
        ax.text(x + 0.95, y + 1.22, name, ha="center", fontsize=9, weight="bold")
        ax.text(x + 0.95, y + 0.55, txt, ha="center", va="center", fontsize=6.1, color="#374151")
    ax.set_title("LRB measurement taxonomy \u2014 everything the prototype records", fontsize=13)
    save(fig, "f6_metrics_taxonomy.png")

# ---- F7: field procedure --------------------------------------------------------
def f7():
    phases = [
        ("PHASE 0 \u2014 BENCH", "Install app \u2192 verify selftest OK \u2192 fingerprint capabilities\n\u2192 TX/RX 10 m sanity \u2192 confirm CSVs + manifest"),
        ("PHASE 1 \u2014 BASELINE WALK-AWAY", "1M legacy TX at 0 dBm/ +4 dBm \u2192 walk 10\u2192100 m\n\u2192 markers every 10 m \u2192 find 0%-PRR distance"),
        ("PHASE 2 \u2014 CODED PHY WALK-AWAY", "Extended Coded TX \u2192 walk 100\u21921500 m (open terrain)\n\u2192 markers 50/100/200/500/1000/1500 m \u2192 PRR curve"),
        ("PHASE 3 \u2014 FIXED-GRID PRR", "At each bin: \u2265 100 packets per PHY, paired interleaved\n\u2192 Wilson CI per bin \u2192 Mann-Whitney U between PHYs"),
        ("PHASE 4 \u2014 ENERGY LONG-RUN", "Screen off, airplane mode, beacon-only 1\u20133 h\n\u2192 \u00b5Ah drain per PHY/interval \u2192 reserve-runtime projection"),
        ("PHASE 5 \u2014 WINDOWS GROUND STATION", "laptop logger at fixed point + payload-GPS distance\n\u2192 cross-platform reception matrix"),
    ]
    fig, ax = plt.subplots(figsize=(9, 9), constrained_layout=True)
    ax.set_xlim(0, 10); ax.set_ylim(0, len(phases) * 1.7 + 0.5); ax.axis("off")
    y = len(phases) * 1.7 - 1.2
    for i, (title, body) in enumerate(phases):
        ax.add_patch(FancyBboxPatch((0.4, y - 1.15), 9.2, 1.5, boxstyle="round,pad=0.12",
                     fc="#EFF6FF" if i % 2 == 0 else "#F8FAFC", ec="#4C6EF5", lw=1.4))
        ax.text(0.7, y - 0.12, title, fontsize=11, weight="bold")
        ax.text(0.7, y - 0.78, body, fontsize=9, color="#374151")
        if i < len(phases) - 1:
            ax.add_patch(FancyArrowPatch((5.0, y - 1.2), (5.0, y - 1.75),
                         arrowstyle="-|>", mutation_scale=16, color="#64748B", lw=1.6))
        y -= 1.7
    ax.set_title("LRB field campaign \u2014 phased procedure", fontsize=13)
    save(fig, "f7_procedure.png")

f1(); f2(); f3(); f4(); f5(); f6(); f7()
print("ALL FIGURES DONE")
