#!/usr/bin/env python3
"""Generate a synthetic LRB session (Android CSV schema) to validate the
analysis toolkit end-to-end with KNOWN ground truth parameters."""
import csv, math, os, random, sys

out = sys.argv[1] if len(sys.argv) > 1 else "/tmp/lrb_synth"
os.makedirs(out, exist_ok=True)

TRUE_PL0, TRUE_N = 60.0, 2.6          # model: RSSI(d) = -PL0 - 10n log10 d at 0 dBm ref
TRUE_TX = 4.0                          # effective dBm folded into PL0 for test

random.seed(42)
scan_rows = ["ts_mono_ms,ts_unix_ms,mac,dev_id,seq,claimed_phy,actual_phy_primary,"
             "actual_phy_secondary,mode,interval_ms,batt_pct,rssi_dbm,adv_tx_power,"
             "encrypted,gps_valid,lat,lon,alt_m,speed_kmh,heading_deg,gps_age_s,"
             "ts_unix_payload,message,payload_len,crc_ok,dup,rx_lat,rx_lon,rx_alt_m,"
             "rx_fix_acc_m,rx_sats_used,rx_sats_view,distance_m,dist_method,pl_model_n"]

devs = ["AABBCCDDEEFF0001"]
base = [12.9716, 77.5946]
seq = 0
# walk-away test: distance grows 10 m -> 1200 m over 400 unique packets
for i in range(400):
    seq += 1
    d = 10 + (i / 399) * 1190
    phy = 3 if i % 3 == 0 else 0     # alternate Coded/1M every 3rd packet
    rssi = -TRUE_PL0 - 10 * TRUE_N * math.log10(max(d, 1.0)) + random.gauss(0, 3.5)
    delivered = rssi > (-96 if phy == 0 else -103)  # nRF52840-class sensitivity
    for rx in range(2 if delivered else 1):          # occasional duplicate on delivery
        dup = 0 if rx == 0 else 1
        lat = base[0] + d / 111320.0
        scan_rows.append(",".join([
            str(i * 10000), str(1765500000000 + i * 10000), "AA:BB:CC:DD:EE:FF",
            devs[0], str(seq), str(phy), "CODED" if phy == 3 else "LE_1M", "",
            "1", "10000", "76", f"{rssi:.1f}", "", "0", "1",
            f"{lat:.7f}", f"{base[1]:.7f}", "920", "0", "", "2",
            str(1765500000 + i), "SOS TEST 01", "47", "1", str(dup),
            f"{base[0]:.7f}", f"{base[1]:.7f}", "920", "3.5", "9", "12",
            f"{d:.2f}", "PAYLOAD_GPS", "2.6"]))

with open(os.path.join(out, "scan_events.csv"), "w") as f:
    f.write("\n".join(scan_rows) + "\n")

tel_rows = ["ts_unix_ms,ts_mono_ms,batt_pct,batt_mv,charge_counter_uah,current_ua,charging,"
            "plugged,screen_on,doze,powersave,thermal_status,cpu_pct,mem_avail_mb,mem_total_mb,"
            "bt_on,net_online,gnss_sats_used,gnss_sats_view,fix_acc_m,lat,lon,alt_m,speed_mps,"
            "cn0_avg_dbhz,hdop,app_pss_kb"]
for i in range(3600):  # 1 h @ 1 Hz
    tel_rows.append(",".join([
        str(1765500000000 + i * 1000), str(i * 1000), str(max(0, 100 - i // 36)), "4350",
        str(3_500_000 - i * 55), "-35000", "0", "0", "0", "0", "0", "0", "12.5",
        "3200", "8000", "1", "0", "9", "12", "3.5", f"{base[0]:.7f}", f"{base[1]:.7f}",
        "920", "0", "30.2", "1.1", "48210"]))
with open(os.path.join(out, "telemetry.csv"), "w") as f:
    f.write("\n".join(tel_rows) + "\n")

print(f"synthetic session written to {out} (true n={TRUE_N}, PL0={TRUE_PL0}, "
      f"battery drain 55 µA/s = 198 mAh/h)")
