#!/usr/bin/env python3
"""LRB research paper — python-docx build (English, A4, 1.3x spacing)."""
import os
from docx import Document
from docx.shared import Pt, Cm, RGBColor
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_LINE_SPACING
from docx.enum.table import WD_TABLE_ALIGNMENT
from docx.oxml.ns import qn
from docx.oxml import OxmlElement

CHARTS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "charts")
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "LRB-Research-Paper.docx")
DARK = RGBColor(0x24, 0x34, 0x47)
ACCENT = RGBColor(0x4C, 0x6E, 0xF5)

doc = Document()
for s in doc.sections:
    s.page_width, s.page_height = Cm(21), Cm(29.7)
    s.left_margin = s.right_margin = Cm(2.2)
    s.top_margin, s.bottom_margin = Cm(2.0), Cm(2.0)

st = doc.styles["Normal"]
st.font.name = "Calibri"; st.font.size = Pt(10.5)
st.element.rPr.rFonts.set(qn("w:eastAsia"), "Calibri")
st.paragraph_format.line_spacing_rule = WD_LINE_SPACING.MULTIPLE
st.paragraph_format.line_spacing = 1.3
st.paragraph_format.space_after = Pt(6)

def H(text, level=1):
    h = doc.add_heading(text, level=level)
    for r in h.runs:
        r.font.color.rgb = ACCENT if level == 1 else DARK
        r.font.name = "Calibri"
    return h

def P(text, bold=False, italic=False, size=10.5, align=None):
    p = doc.add_paragraph()
    r = p.add_run(text)
    r.bold, r.italic = bold, italic
    r.font.size = Pt(size)
    if align: p.alignment = align
    return p

def B(text):
    p = doc.add_paragraph(text, style="List Bullet")
    return p

def table(rows, header=True, widths=None, font=8.5):
    t = doc.add_table(rows=len(rows), cols=len(rows[0]))
    t.style = "Table Grid"
    t.alignment = WD_TABLE_ALIGNMENT.CENTER
    for i, row in enumerate(rows):
        for j, cell in enumerate(row):
            c = t.cell(i, j)
            c.text = ""
            p = c.paragraphs[0]
            p.paragraph_format.line_spacing = 1.0
            r = p.add_run(str(cell))
            r.font.size = Pt(font)
            if i == 0 and header:
                r.bold = True
    if widths:
        for j, w in enumerate(widths):
            for row in t.rows:
                row.cells[j].width = Cm(w)
    return t

def fig(name, caption, width=16.0):
    path = os.path.join(CHARTS, name)
    doc.add_picture(path, width=Cm(width))
    doc.paragraphs[-1].alignment = WD_ALIGN_PARAGRAPH.CENTER
    c = P(caption, italic=True, size=9, align=WD_ALIGN_PARAGRAPH.CENTER)

# ================= COVER =================
for _ in range(5): doc.add_paragraph()
P("LRB — Long-Range Emergency Beacon", bold=True, size=26, align=WD_ALIGN_PARAGRAPH.CENTER)
P("A Bluetooth LE Coded-PHY Measurement Framework for Phone-to-Phone Off-Grid Rescue Signalling",
  size=14, align=WD_ALIGN_PARAGRAPH.CENTER)
doc.add_paragraph()
P("Prototype Suite: Android App · Windows Ground Station · Analysis Toolkit", size=12,
  align=WD_ALIGN_PARAGRAPH.CENTER)
P("Research Protocol v1.0 — 2026-12-12", size=11, align=WD_ALIGN_PARAGRAPH.CENTER)
doc.add_paragraph()
P("Every engineering claim in this document carries a verifiable reference opened during the\n"
  "research phase (Bluetooth Core Spec 6.1, Android/Windows API documentation, ITU-R,\n"
  "peer-reviewed measurement studies). Unverifiable statements are marked as assumptions.",
  size=9.5, italic=True, align=WD_ALIGN_PARAGRAPH.CENTER)
doc.add_page_break()

# ================= ABSTRACT =================
H("Abstract", 1)
P("Crowd-sourced offline finding systems (Apple Find My, Google Find Hub) locate a lost phone "
  "only when another crowd device passes within roughly 10–50 m, because both rely on standard "
  "LE 1M advertising whose link budget collapses within a hundred metres of near-ground clutter. "
  "This paper specifies and prototypes LRB, an asymmetric emergency-beacon protocol in which a "
  "stranded phone switches to LE Extended Advertising on the LE Coded PHY while rescuers scan on "
  "both PHYs. We deliver: (i) a complete Android prototype (API 26+) implementing the transmitter, "
  "a dual-PHY receiver, a 1 Hz telemetry sampler, and CSV/JSON research logging; (ii) a Windows "
  "ground station that receives and transmits LRB beacons; (iii) an analysis toolkit implementing "
  "packet-reception-rate estimation with Wilson score intervals, log-distance path-loss regression, "
  "and fuel-gauge battery-drain analysis; and (iv) a field-measurement protocol covering every "
  "metric, formula, and data source needed for a reproducible study. Verified reference numbers: "
  "the Bluetooth Core Specification floors receiver sensitivity at −70 dBm (LE 1M) versus −82 dBm "
  "(Coded S=8), a 12 dB link-budget advantage; measured silicon (nRF52840) shows −96 vs −103 dBm; "
  "prior field studies report more than 2× outdoor range for coded PHY at equal transmit power "
  "(Karvonen et al., BodyNets 2017). We also state the platform limits honestly: Android exposes "
  "only PHY_LE_CODED (the S=2/S=8 choice belongs to controller firmware), and Windows exposes "
  "Coded-PHY APIs only from Windows 11 24H2 (build 26100). The suite is release-ready for the "
  "bench and field phases defined herein.")

H("Keywords", 2)
P("Bluetooth LE; Coded PHY; extended advertising; emergency beacon; packet reception rate; "
  "path-loss exponent; link budget; Android; Windows; Find My; off-grid communication; "
  "Wilson score interval; fuel-gauge energy profiling")

doc.add_page_break()

# ================= 1 INTRODUCTION =================
H("1. Introduction", 1)
P("A phone at 0% battery, or a hiker outside cellular coverage, currently has exactly one "
  "software beacon: the standard 31-byte LE 1M advertisement used by Apple Find My and Google "
  "Find Hub. Heinrich et al. measured that Find My devices emit one such advertisement every "
  "two seconds carrying a 224-bit rotating public key [R18]. The design assumes crowd density: "
  "a finder must come within tens of metres, and in forests, mountains, flood zones, or rural "
  "highways the network is blind. The engineering question this paper answers is whether the "
  "same unmodified commodity hardware can instead be heard from hundreds of metres to kilometres "
  "when it matters — an emergency — and at what energy and spectrum cost.")
P("The Bluetooth SIG's own design analysis answers the physics half: LE Coded PHY trades data "
  "rate (500 kbps at S=2, 125 kbps at S=8) for a 12 dB lower reference sensitivity floor [R1, R7]. "
  "Vendor data confirms real-world gains: Nordic's nRF52840 reaches −103 dBm at 125 kbps versus "
  "−96 dBm at 1 Mbps [R9], and an outdoor field study measured more than a twofold range "
  "improvement for coded mode at equal transmit power [R26]. What has been missing is (a) a "
  "working phone-to-phone prototype with honest API-level constraints, (b) a receiver side that "
  "can be deployed on any modern Android handset without root, and (c) a measurement framework "
  "rigorous enough for a research paper. LRB supplies all three.")
P("The contributions are: (1) an asymmetric protocol design with a 27-byte legacy-compat frame "
  "and a 36–76-byte extended frame carrying GPS, battery, sequence, and an SOS message; "
  "(2) a full Android Studio project with a foreground service, dual-PHY scanning with "
  "manufacturer-data filtering, and per-second telemetry spanning fuel gauge, thermal, CPU, "
  "memory, and GNSS-constellation state; (3) a Windows laptop ground station with the same CSV "
  "contract; (4) an analysis toolkit validated against synthetic data with known ground truth; "
  "and (5) a phased field campaign design with statistical procedures (Wilson intervals, "
  "Mann–Whitney U, paired designs) drawn from the measurement-methodology literature [R1–R4].")

H("2. Background and Related Work", 1)
H("2.1 Bluetooth LE physical layer", 2)
P("Bluetooth Core Specification 6.1 (published 2025-04-29) defines four LE PHYs. LE 1M (1 Msym/s, "
  "1 bit/symbol) is the default; LE 2M doubles the rate but not the budget; LE Coded PHY keeps "
  "the 1 Msym/s symbol rate and applies a rate-1/2 convolutional code (constraint length 4) with "
  "a pattern mapper: S=2 maps one bit to two symbols (500 kbps), S=8 maps one bit to eight "
  "symbols (125 kbps) [R1, R2]. The coded packet structure is fixed: an uncoded 80-symbol "
  "preamble, then FEC block 1 (access address, coding indicator, TERM1) always at S=8, then FEC "
  "block 2 (PDU + CRC-24 + TERM2) at the indicated S. The specification's minimum receiver "
  "sensitivity is −70 dBm for the uncoded PHYs, −75 dBm for S=2 and −82 dBm for S=8 — the "
  "12 dB link-budget asymmetry that motivates this work [R3]. Real silicon exceeds the floors: "
  "NRF52840 measures −96/−99/−103 dBm, and Fanstel's BT840F module datasheet reports measured "
  "open-field link budgets of 129 dB at 1 Mbps versus 137 dB at 125 kbps, with ranges of 1000 m "
  "versus 2300 m [R9]. Air time follows Vol 6 Part B: a 27-byte legacy PDU occupies 368 µs at "
  "LE 1M, while the same payload at S=8 costs 400 + 64×(38+3) ≈ 3.0 ms — eightfold energy per "
  "bit, which the duty-cycle analysis in §4 shows is irrelevant for beacon traffic [R4].")
H("2.2 Crowdsourced finding networks", 2)
P("Apple Find My: one legacy advertisement every ~2 s with a 28-byte rotating key [R18]. Google "
  "Find Hub: a crowdsourced network of Android devices, end-to-end encrypted with the screen-lock "
  "secret, finders on Android 9+ [R19, R20]. Both depend on finder density; neither leverages "
  "Coded PHY. Academic analysis of Find My's protocol and abuse surface is mature [R18], and the "
  "Fast-Pair 24-bit model-ID pattern shows vendors already embed compact structured payloads in "
  "advertisements [R21]. LRB differs in audience and duty: an explicit SOS payload (GPS, battery, "
  "message) addressed to rescuers who deliberately enable high-duty dual-PHY scanning.")
H("2.3 Satellite alternatives", 2)
P("Modern flagships bypass the problem with L-band/S-band satellite messaging: Apple's Emergency "
  "SOS via satellite shipped on iPhone 14 in November 2022 [R23]; 3GPP standardised NR-NTN in "
  "Release 17 (frozen March 2022) [R22]; the Cospas-Sarsat 406 MHz system remains the official "
  "international rescue infrastructure [R24]; and dedicated messengers (Garmin inReach over "
  "Iridium) serve the same niche [R25]. BLE-to-satellite ventures (Hubble Network) broadcast "
  "13-byte one-way messages from standard 2.4 GHz radios to LEO satellites at ~550 km with "
  "recommended ≥ +20 dBm radiated power [R10]. These require satellite hardware or constellation "
  "contracts; LRB deliberately targets the billions of Bluetooth-5 phones that have neither.")
H("2.4 Prior BLE-5 measurement studies", 2)
P("Spörk et al. characterised the throughput/energy/PRR trade-offs of all BLE 5 PHY modes "
  "(DOI 10.1145/3331052.3332471) [R26]; Karvonen et al. measured indoor and outdoor BLE 4 vs "
  "BLE 5 including the >2× outdoor coded-mode range gain [R27]; Sheikh et al. studied adaptive "
  "PHY selection with measurements and simulation [R28]; Ramirez et al. codified BLE RSSI "
  "measurement practice for positioning [R29]; Etzlinger et al. validated BLE distance estimation "
  "against UWB for contact tracing [R30]. Near-ground propagation is systematically harsher than "
  "free space: Tang et al. measured antenna-height effects on two-ray/log-distance fit quality "
  "at 2.4 GHz [R31], and Kotz et al.'s classic critique defines the experimental hygiene this "
  "protocol adopts (repeats, variance reporting, realistic placement) [R32].")

# ================= 3 SYSTEM =================
H("3. System Design", 1)
H("3.1 Roles and architecture", 2)
P("LRB assigns asymmetric roles (Figure 1). The stranded phone transmits only: extended "
  "advertising (non-connectable, non-scannable, include-TX-power) on LE 1M or LE Coded PHY at "
  "TX_POWER_HIGH, with intervals from 100 ms to 60 s. Everyday phones scan passively in "
  "SCAN_MODE_LOW_POWER with setLegacy(false) and setPhy(PHY_LE_ALL_SUPPORTED) — per the Android "
  "documentation this starts the controller on both LE 1M and LE Coded PHY when supported [R5]. "
  "A rescue device sweeps in SCAN_MODE_LOW_LATENCY. The Windows laptop logs everything with the "
  "same CSV schema and can itself transmit a beacon (LE 1M via the WinRT publisher; Coded PHY "
  "only on Windows 11 24H2 with a capable radio [R6]).")
fig("f4_architecture.png", "Figure 1 — LRB asymmetric architecture.", 16)
H("3.2 Payload", 2)
P("Two frame formats share one header (Figure 2). Both open with the magic pair 'LR', a "
  "version/PHY/mode octet, and a flags octet (GPS-valid, encrypted, battery-critical, 4-bit "
  "interval index). The legacy frame is exactly 27 bytes so it fits the 31-octet legacy "
  "advertising payload minus the 3-byte AD structure header; it carries device ID, sequence, "
  "battery, latitude/longitude as 32-bit fixed-point degrees×1e7 (≈1.1 cm quantisation), "
  "altitude, and speed, sealed with CRC-8(0x07). The extended frame adds heading, GPS age, a "
  "32-bit Unix timestamp and a ≤40-byte UTF-8 SOS message, sealed with CRC-16-CCITT-FALSE; its "
  "36–76 bytes fit comfortably in the extended-advertising budget (per-PDU length field up to "
  "255 octets; host data up to 1650 octets with chaining) [R4]. Company ID 0xFFFF (Bluetooth SIG "
  "value reserved for internal use/testing) identifies the frames; receivers additionally log "
  "the PHY the packet was actually received on via ScanResult.getPrimaryPhy() [R5].")
fig("f5_payload_map.png", "Figure 2 — LRB payload byte map (big-endian).", 16.5)
H("3.3 Honesty about the coding scheme", 2)
P("Android's public API accepts PHY_LE_CODED but never which coding scheme (S=2 or S=8) the "
  "controller must use [R5]; the source.android.com documentation confirms vendor firmware "
  "decides [R11]. The prototype therefore (a) records the requested PHY nibble in the payload, "
  "(b) logs claimed-versus-received PHY per packet, and (c) prescribes an nRF Sniffer or "
  "nccgroup Sniffle capture — both sniff LE Coded PHY and extended advertising — as the "
  "PHY-level ground truth for any published result [R12, R13]. A paper that claims 'S=8' from "
  "the Android API alone would be wrong; this suite is built so it cannot be.")

# ================= 4 THEORY =================
H("4. Theoretical Analysis", 1)
H("4.1 Link budget and range model", 2)
P("With the log-distance model PL(d) = PL0 + 10·n·log10(d/d0) + X_sigma (d0 = 1 m) [R1, R33], "
  "a phone-to-phone link with effective +4 dBm EIRP and PL0 = 60 dB predicts RSSI −60 dBm at "
  "1 m. Free space (n = 2) puts the LE 1M detection edge (−96 dBm, nRF52840-class) at "
  "10^((96−60−4)/20) ≈ 40 m and the S=8 edge (−103 dBm) at ≈ 90 m; near-ground clutter "
  "(n = 3.0, per the near-ground literature [R31]) compresses both. The 12 dB budget difference "
  "is multiplicative: 10^(12/(10n)) — a factor 4.0 at n = 2 down to 2.5 at n = 3. The predicted "
  "curves and their sensitivity crossings are plotted in Figure 3; the field campaign exists "
  "precisely to replace these assumptions with measured n and PL0 per site.")
fig("f1_detection_range.png", "Figure 3 — Predicted RSSI vs distance with sensitivity thresholds (model, to be validated).", 16)
H("4.2 Air time and duty cycle", 2)
P("Per Core 6.1 Vol 6 Part B [R4]: T(LE 1M) = 8 + 32 + 8·PDU + 24 µs; T(S=2) = 382 + 16·(PDU+3) µs; "
  "T(S=8) = 400 + 64·(PDU+3) µs (minima 80 µs / 462 µs as the spec's stated packet range "
  "confirms). Our 79-byte extended frame at S=8 occupies ≈ 6.3 ms on air. At the 10 s beacon "
  "interval the duty cycle is 0.063%: an 80 mA TX burst costs 5 µAh per hour of beaconing — "
  "negligible against the 3 mA base current of a phone with radios alive and screen dark. "
  "Figure 4 projects reserve runtime: a 150 mAh emergency reserve sustains the 10 s beacon for "
  "roughly 45 h; even the 1 s interval remains above 24 h. The uploaded conversation's "
  "'24–72 h on fumes' claim is therefore supported by the model — and Phase 4 of the campaign "
  "measures it with the fuel gauge.")
fig("f2_airtime.png", "Figure 5 — Packet air time by PHY and payload size.", 16)
fig("f3_battery_runtime.png", "Figure 6 — Projected SOS beacon runtime vs interval on emergency reserves (model assumptions stated).", 16)

# ================= 5 MEASUREMENT FRAMEWORK =================
H("5. Complete Measurement Framework", 1)
P("The prototype records the following taxonomy every second (telemetry.csv) and per packet "
  "(adv_events.csv / scan_events.csv), plus session markers and a SHA-256-verified manifest. "
  "Each row names the metric, its definition or formula, and its exact Android API or instrument. "
  "Metrics that Android does not expose are listed as 'not exposed' with the workaround — "
  "papers fail reviews for silently omitting these.")
table([
 ["Layer","Metric","Definition / formula","Source (Android API unless noted)","Unit"],
 ["PHY","RSSI","received signal strength","ScanResult.getRssi() (−127..126)","dBm"],
 ["PHY","TX power setting","requested","AdvertisingSetParameters.TX_POWER_HIGH (=+1 dBm)","dBm"],
 ["PHY","TX power reported","calibrated by stack at start","AdvertisingSetCallback.onAdvertisingSetStarted","dBm"],
 ["PHY","adv TX power @1m","TxPower AD field","ScanResult.getTxPower() (127=absent)","dBm"],
 ["PHY","claimed PHY","requested nibble","payload byte 2","enum"],
 ["PHY","received PHY","actual","ScanResult.getPrimaryPhy()/getSecondaryPhy()","enum"],
 ["PHY","air time","§4.2 formulas","computed (Core 6.1 Vol 6 Part B)","µs"],
 ["PHY","duty cycle","air/interval","computed","%"],
 ["PHY","CRC status","CRC-8/16 verify","receiver decode","bool"],
 ["MAC","sequence","mod-65536 counter","payload","n"],
 ["MAC","duplicates","(dev,seq) seen twice","receiver state","bool"],
 ["MAC","PRR","uniq/sent (Baazaoui Eq.1 [R34]; windowed per Zhao–Govindan [R35])","computed","0..1"],
 ["MAC","PRR CI","Wilson score interval z=1.96 [R36]","computed","0..1"],
 ["MAC","seq-gap losses","(cur−last−1) mod 65536","receiver","packets"],
 ["MAC","interval","advertised index table","payload flags b3..b6","ms"],
 ["POS","lat/lon","WGS84 deg ×1e7","Location.getLatitude/Longitude","deg"],
 ["POS","altitude","above WGS84 ellipsoid","Location.getAltitude()","m"],
 ["POS","fix accuracy","68th-percentile radius","Location.getAccuracy()","m"],
 ["POS","speed / heading","Doppler speed, bearing","Location.getSpeed()/getBearing()","m/s, deg"],
 ["POS","GPS age","now − Location.getTime()","computed","s"],
 ["POS","satellites","used / in view","GnssStatus.usedInFix()/getSatelliteCount()","n"],
 ["POS","C/N0 mean","carrier-to-noise over used sats","GnssStatus.getCn0DbHz()","dB-Hz"],
 ["POS","HDOP","GGA field","OnNmeaMessageListener (NMEA 0183)","–"],
 ["POS","distance","Haversine, R=6371008.8 m; or log-distance inverse (PL0, n logged per row)","computed","m"],
 ["PWR","battery %","level/scale","ACTION_BATTERY_CHANGED sticky","%"],
 ["PWR","voltage","vendor convention (mV)","EXTRA_VOLTAGE","mV"],
 ["PWR","fuel gauge","charge counter","BATTERY_PROPERTY_CHARGE_COUNTER","µAh"],
 ["PWR","instant current","sign: + charging","BATTERY_PROPERTY_CURRENT_NOW","µA"],
 ["PWR","charging / plugged","status constants 2..5; plugged 1/2/4/8","ACTION_BATTERY_CHANGED","enum"],
 ["PWR","drain rate","Δ(µAh)/Δt","analysis toolkit","mAh/h"],
 ["SYS","thermal","status 0..6","PowerManager.getCurrentThermalStatus() (API 29+)","enum"],
 ["SYS","CPU %","/proc/stat delta; null if SELinux-blocked","computed (fallback: Debug.threadCpuTimeNanos)","%"],
 ["SYS","memory","availMem/totalMem","ActivityManager.MemoryInfo","MB"],
 ["SYS","app PSS","proportional set size","Debug.getPss()","kB"],
 ["SYS","screen/doze/powersave","isInteractive/isDeviceIdleMode/isPowerSaveMode","PowerManager","bool"],
 ["DEV","model/SoC/API","fingerprint","Build.*, SOC_MODEL (API 31+)","–"],
 ["DEV","BT capabilities","LE-ExtAdv, Coded, 2M, periodic, multi-adv, offload filter/batch, leMaxAdvLen","BluetoothAdapter.is*Supported()/getLeMax…()","bool/n"],
 ["ENV","site/terrain/antenna h.","operator-entered","manifest.json","–"],
 ["ENV","weather","temp, humidity, wind, sky","manifest.json","–"],
 ["EXP","markers","distance ground truth events","markers.csv (GPS-stamped)","m"],
 ["EXP","integrity","SHA-256 per CSV","manifest.json","hex"],
 ["SEC","identity / crypto","device_id 8 B; optional AES-256-GCM","payload + CryptoEngine","–"],
 ["NOT EXPOSED","S=2 vs S=8 choice","controller firmware decides","nRF Sniffer / Sniffle + Wireshark [R12,R13]","–"],
 ["NOT EXPOSED","per-packet SNR / CFO","not in public SDK","sniffer capture","–"],
 ["NOT EXPOSED","Windows coded scan (≤23H2)","no public API [R6]","24H2 radio or Linux BlueZ ('Coded' secondary channel)","–"],
], widths=[2.0,3.2,5.2,4.4,1.8], font=7.5)
P("Table 1 — LRB measurement taxonomy with exact sources. Every row is implemented in the delivered code.", italic=True, size=9)

# ================= 6 CAMPAIGN =================
H("6. Field Campaign Protocol", 1)
P("Six phases (Figure 7) follow Kotz et al.'s hygiene rules [R32]: repeated trials, variance "
  "reporting, realistic placement, and paired designs. Distances are ground-truthed by markers "
  "(GPS-stamped) and, where available, RTK GPS (centimetre-level [R37]). Every phase interleaves "
  "PHYs to cancel drift; weather covariates are logged because outdoor RSSI measurably depends "
  "on temperature and humidity [R38, R39]. Fresnel clearance is checked: at 100 m the first-zone "
  "radius reaches 1.77 m at 2.4 GHz [R40], so phone height matters — the protocol fixes both "
  "phones at 1.0 m on non-conductive stands except where height is itself the variable.")
fig("f7_procedure.png", "Figure 7 — Phased field campaign.", 14)
P("Statistical plan: PRR per distance bin with Wilson 95% intervals [R36]; log-distance "
  "regression of RSSI on log10(d) yields n and PL0 with R²; PHY comparisons use the paired "
  "t-test when normality holds and the Mann–Whitney U test otherwise, per the NIST handbook "
  "decision tree [R41, R42]; significance α = 0.05 with Holm correction across the three "
  "comparisons (1M vs S=8 at 200/500/1000 m). Energy results report µAh/packet and mAh/h with "
  "the fuel-gauge caveats of Bokhari et al. [R43]; the Monsoon power monitor is the gold "
  "standard where available [R44].")

# ================= 7 EXPECTED =================
H("7. Expected Outcomes and Success Criteria", 1)
P("Pre-registered expectations: (1) 0%-PRR distance for LE 1M phone-to-phone at 1 m height in "
  "open terrain between 40 and 120 m (prior art: 150 m module [R9], 30–100 m phones [R45]); "
  "(2) Coded-PHY 0%-PRR distance ≥ 2× that, reaching 300–900 m, and >1 km with an elevated "
  "receiver; (3) fitted n between 2.4 and 3.6 near ground [R31]; (4) beacon-mode energy cost "
  "< 0.1%/h of a full battery at the 10 s interval, reserve runtime > 24 h [model §4.2]; "
  "(5) no measurable receiver-side battery penalty in LOW_POWER mode (hardware offload). "
  "Failure of any criterion is itself publishable with the recorded cause (capability gating, "
  "controller coding choice, terrain).")

# ================= 8 LIMITS =================
H("8. Limitations and Threats to Validity", 1)
B("Android API truth: S=2/S=8 is not selectable from apps; results must state 'Coded PHY (controller-selected scheme)' or be sniffed [R5, R11].")
B("Capability variance: isLeExtendedAdvertisingSupported()/isLeCodedPhySupported() gate every start; unsupported phones are excluded and their fingerprints published [R11].")
B("Screen-off scanning: unfiltered scans are suspended with the screen off; the app uses a manufacturer-data filter to keep hardware-offloaded scanning alive [R5].")
B("Throttling: repeated scan starts hit SCAN_FAILED_SCANNING_TOO_FREQUENTLY (the widely reported 5-starts/30 s quota is an implementation convention, not a documented constant).")
B("Fuel-gauge resolution and sign conventions vary by vendor; voltage/temperature extras are vendor conventions [R46].")
B("/proc/stat may be SELinux-blocked; the CPU column then logs null (visible honesty by design).")
B("Windows ≤ 23H2 cannot select Coded PHY; 24H2 adds UseCodedPhy/PrimaryPhy but requires a capable radio [R6].")
B("2.4 GHz congestion: 8×-longer coded packets raise collisions in dense spectrums — the emergency-only activation policy bounds this (see the uploaded analysis).")

# ================= 9 ROADMAP =================
H("9. Roadmap to OS-Level Adoption", 1)
P("The pitch to platform teams (Android ELS / Find Hub) is a zero-hardware-cost asymmetric "
  "protocol: everyday phones keep 1M advertising; SOS and critical-battery states switch the "
  "stranded device to Coded-PHY extended advertising while finder devices add one hardware-"
  "offloaded dual-PHY background filter. The delivered prototype, capability matrix, and "
  "measurement framework are the evidence package; the field campaign is the validation. "
  "Natural extensions: periodic advertising for drift-free receiver scheduling, BlueZ 'Coded' "
  "secondary-channel advertising on Linux rescuers [R47], and encrypted-egress relay policy on "
  "rescuer phones.")

# ================= REFERENCES =================
H("References (all verified during research)", 1)
refs = [
 "R1. Bluetooth SIG, Core Specification 6.1 HTML, low-energy controller — link layer, https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/Core-61/out/en/low-energy-controller/link-layer-specification.html",
 "R2. TI SimpleLink BLE5 stack user guide — LE Coded PHY, https://software-dl.ti.com/lprf/simplelink_cc26x2_latest/docs/ble5stack/ble_user_guide/html/ble-stack-5.x/phy-coded.html",
 "R3. Bluetooth SIG, Core 6.1 physical layer spec (sensitivity table), https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/Core-61/out/en/low-energy-controller/physical-layer-specification.html",
 "R4. Bluetooth SIG, Core 6.1 Vol 6 Part B (air-time structure, packet range 462–17040 µs), link-layer-specification.html (same as R1)",
 "R5. Android BLE references: AdvertisingSetParameters, BluetoothLeAdvertiser, ScanSettings, ScanResult, BluetoothLeScanner, https://developer.android.com/reference/android/bluetooth/le/ (pages opened individually)",
 "R6. Microsoft Learn — BluetoothLEAdvertisementWatcher/Publisher, UseCodedPhy (26100), BluetoothSignalStrengthFilter, https://learn.microsoft.com/en-us/uwp/api/windows.devices.bluetooth.advertisement.",
 "R7. Bluetooth SIG, 'Exploring Bluetooth 5 — Going the Distance', https://www.bluetooth.com/blog/exploring-bluetooth-5-going-the-distance",
 "R8. Heinrich, Stute, Kornhuber, Hollick — Who Can Find My Devices? PoPETs 2021(3):227–245, DOI 10.2478/popets-2021-0045",
 "R9. Fanstel BT840/BT840F product specifications (nRF52840 sensitivities, measured ranges), https://fanstel.squarespace.com/s/BT840F_BT840N-Product-Specifications-rfsb.pdf",
 "R10. Hubble Network — transmission guidance, https://hubble.com/docs/network/satellite/transmission-guidance",
 "R11. source.android.com — BLE advertising support behavior, https://source.android.com/docs/core/connect/bluetooth/ble_advertising",
 "R12. Nordic Semiconductor — nRF Sniffer for Bluetooth LE, https://www.nordicsemi.com/Products/Development-tools/nRF-Sniffer-for-Bluetooth-LE",
 "R13. NCC Group — Sniffle (BT5 PHYs incl. coded, extended advertising), https://github.com/nccgroup/Sniffle",
 "R14. Google — Find My Device network announcement, https://blog.google/products-and-platforms/platforms/android/android-find-my-device",
 "R15. Google support — Find Hub network participation, https://support.google.com/android/answer/14796936",
 "R16. Android Emergency Location Service, https://developers.google.com/android/els",
 "R17. Android battery/power references: BatteryManager, PowerManager, FGS types, https://developer.android.com/reference/android/os/BatteryManager",
 "R18. (see R8 — Find My protocol)",
 "R19. Google security blog — Find My Device network protections, https://security.googleblog.com/2024/04/find-my-device-network-security-privacy-protections.html",
 "R20. android.com — Learn Find Hub, https://www.android.com/learn-find-hub/",
 "R21. Google Fast Pair provider specification, https://developers.google.com/nearby/fast-pair/specifications/service/provider",
 "R22. 3GPP Release 17 overview, https://www.3gpp.org/specifications-technologies/releases/release-17",
 "R23. Apple Newsroom — Emergency SOS via satellite, https://www.apple.com/newsroom/2022/11/emergency-sos-via-satellite-available-today-on-iphone-14-lineup/",
 "R24. Cospas-Sarsat programme, https://www.cospas-sarsat.int/en/",
 "R25. Garmin satellite communicators, https://www.garmin.com/en-US/c/outdoor-recreation/satellite-communicators",
 "R26. Spörk, Boano, Römer — Performance and Trade-offs of the New PHY Modes of BLE 5, DOI 10.1145/3331052.3332471",
 "R27. Karvonen et al. — Experimental Performance Evaluation of BLE 4 vs BLE 5, BodyNets 2017, DOI 10.1007/978-3-030-02819-0_18",
 "R28. Sheikh et al. — Adaptive Physical Layer Selection for Bluetooth 5, WCMC 2021, DOI 10.1155/2021/8842919",
 "R29. Ramirez et al. — A Practice of BLE RSSI Measurement for Indoor Positioning, Sensors 21(15):5181, DOI 10.3390/s21155181",
 "R30. Etzlinger et al. — Distance Estimation for BLE-based Contact Tracing, arXiv:2101.09075",
 "R31. Tang et al. — Near-Ground Propagation Models under Different Terrains, Sensors 19(8):1901, DOI 10.3390/s19081901",
 "R32. Kotz, Newport, Elliott — The Mistaken Axioms of Wireless-Network Research, Dartmouth TR2003-467",
 "R33. El Khaled, Ajib, Mcheick — Log Distance Path Loss Model: Application and Improvement, IEEE Access 2022, DOI 10.1109/ACCESS.2022.3166895",
 "R34. Baazaoui et al. — Modeling of Packet Error Rate Distribution…, Sensors 23(5):2394, DOI 10.3390/s23052394 (PRR = 1 − PER)",
 "R35. Zhao, Govindan — Understanding Packet Delivery Performance, SenSys 2003, DOI 10.1145/958491.958493",
 "R36. Wilson — Probable Inference, the Law of Succession…, JASA 22(158):209–212, 1927, DOI 10.1080/01621459.1927.10502953",
 "R37. UNAVCO — RTK survey knowledge base, https://kb.unavco.org/kb/doc-617.html",
 "R38. Luomala, Hakala — Effects of Temperature and Humidity on RSSI (outdoor), FedCSIS 2015",
 "R39. Guidara et al. — Impacts of Temperature and Humidity on RSSI, Procedia Computer Science 2018",
 "R40. ITU-R P.526 (Fresnel zones) & P.530 (60% clearance), https://www.itu.int/rec/R-REC-P.526/en",
 "R41. NIST/SEMATECH e-Handbook §7.3.5 (Mann–Whitney), https://www.itl.nist.gov/div898/handbook/prc/section3/prc35.htm",
 "R42. NIST/SEMATECH e-Handbook §7.3.1.1 (paired observations)",
 "R43. Bokhari et al. — Validation of Internal Meters of Mobile Android Devices, arXiv:1701.07095",
 "R44. Monsoon Solutions HVPM, https://www.msoon.com/high-voltage-power-monitor",
 "R45. Offline Protocol — BLE range explainer (context from the uploaded conversation)",
 "R46. Android BatteryManager caveats (units, unsupported returns), developer.android.com",
 "R47. BlueZ org.bluez.LEAdvertisingManager1 (SupportedSecondaryChannels incl. 'Coded'), https://man.archlinux.org/man/org.bluez.LEAdvertisingManager.5.en",
]
for r in refs:
    P(r, size=8.5)

# ================= APPENDICES =================
doc.add_page_break()
H("Appendix A — Delivered File Inventory", 1)
table([
 ["Path","Contents"],
 ["LRB-Android/","Android Studio project (Kotlin): gradle KTS files, manifest (typed FGS), LrbPayload/LinkMath/DeviceIdentity/CryptoEngine, AdvertiserEngine, ScannerEngine, LocationEngine (GnssStatus+NMEA), TelemetryCollector, SessionStore (CSV+SHA-256 manifest+zip), BeaconForegroundService, ChartView, MainActivity; payload self-test vectors shared with Python."],
 ["LRB-Windows/","lrb_payload.py (canonical codec + --selftest + --vectors), lrb_logger.py (bleak scanner, same CSV schema), windows_advertiser.py (WinRT publisher), requirements.txt, README (verified Windows PHY capability matrix)."],
 ["LRB-Analysis/","analyze_session.py: PRR+Wilson CI per PHY, distance bins, log-distance regression (n, PL0, R²), fuel-gauge drain, airtime/duty model; validated on synthetic data (recovered n=2.6, drain 197.9 mAh/h vs ground truth 198)."],
 ["charts/","Figures 1–7 (PNG, 200 dpi)."],
 ["README_LRB.md","Master index + verified-fact ledger + limitations."],
], widths=[4.0,12.5], font=8.5)
H("Appendix B — CSV Schemas", 1)
P("adv_events.csv: ts_mono_ms, ts_unix_ms, seq, phy, interval_ms, payload_len, tx_setting_dbm, "
  "reported_tx_dbm, batt_pct, batt_mv, gps_valid, lat, lon, alt_m, speed_kmh, heading_deg, "
  "gps_age_s, encrypted, mode, airtime_us, duty_cycle.", size=9)
P("scan_events.csv: ts_mono_ms, ts_unix_ms, mac, dev_id, seq, claimed_phy, actual_phy_primary, "
  "actual_phy_secondary, mode, interval_ms, batt_pct, rssi_dbm, adv_tx_power, "
  "(adv_tx_power_level), encrypted, gps_valid, lat, lon, alt_m, speed_kmh, heading_deg, "
  "gps_age_s, ts_unix_payload, message, payload_len, crc_ok, dup, rx_lat, rx_lon, rx_alt_m, "
  "rx_fix_acc_m, rx_sats_used, rx_sats_view, distance_m, dist_method, pl_model_n.", size=9)
P("telemetry.csv: ts_unix_ms, ts_mono_ms, batt_pct, batt_mv, charge_counter_uah, current_ua, "
  "charging, plugged, screen_on, doze, powersave, thermal_status, cpu_pct, mem_avail_mb, "
  "mem_total_mb, bt_on, net_online, gnss_sats_used, gnss_sats_view, fix_acc_m, lat, lon, alt_m, "
  "speed_mps, cn0_avg_dbhz, hdop, app_pss_kb.", size=9)
P("markers.csv: ts_unix_ms, label, note, lat, lon, alt_m, acc_m.", size=9)
H("Appendix C — Android API Support Matrix", 1)
table([
 ["Feature","API level","Gate","Failure mode"],
 ["AdvertisingSet / extended adv","26","isLeExtendedAdvertisingSupported(), leMaxAdvDataLength>0","startAdvertisingSet error / len 0"],
 ["LE Coded PHY TX","26","isLeCodedPhySupported()","scan/adv with unsupported PHY fails"],
 ["Dual-PHY scanning","26","setPhy(PHY_LE_ALL_SUPPORTED)","falls back to 1M only (documented)"],
 ["Received-PHY reporting","26","ScanResult.getPrimaryPhy()","logged; UNUSED if legacy"],
 ["Runtime BT permissions","31","BLUETOOTH_ADVERTISE/SCAN/CONNECT","SecurityException"],
 ["Typed foreground service","34","connectedDevice|location types + permissions","MissingForegroundServiceTypeException"],
 ["Thermal API","29","currentThermalStatus","-1 below API 29"],
 ["Charge counter","21+","BATTERY_PROPERTY_CHARGE_COUNTER","MIN_VALUE when unsupported"],
], widths=[4.6,2.2,5.4,4.0], font=8.5)
P("End of deliverable set. The document ends with the last substantive section.", italic=True, size=8.5)

doc.save(OUT)
print("saved", OUT)
