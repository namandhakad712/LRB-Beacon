#!/usr/bin/env python3
"""
LRB Windows ground station — BLE beacon advertiser (transmitter side).

Broadcasts the LRB payload from the Windows laptop using the WinRT
BluetoothLEAdvertisementPublisher, so an Android phone running the LRB app in
RX mode can detect the laptop (Windows->Android baseline test, LE 1M PHY).

Verified platform facts (2026-12, learn.microsoft.com):
 - BluetoothLEAdvertisementPublisher has NO advertising-interval API: the
   interval is chosen by the OS advertising policy. The publisher's Status
   enum is Created/Waiting/Started/Stopping/Stopped/Aborted.
 - Windows 10/11 <= 23H2: no public PHY selection. Windows 11 24H2 (build
   26100) added PrimaryPhy/SecondaryPhy (BluetoothLEAdvertisementPhyType
   .CodedPhy) and BluetoothAdapter.IsLowEnergyCodedPhySupported — Coded PHY
   advertising from Windows is possible only there, with a capable radio.
 - PyWinRT packages: pip install winrt-Windows.Devices.Bluetooth.Advertisement
   winrt-Windows.Storage.Streams (CPython >= 3.11 on Windows).

Usage:
  python windows_advertiser.py --duration 600 --message "SOS TEST 01" \
      --lat 12.9716 --lon 77.5946 --alt 920
"""
from __future__ import annotations

import argparse
import os
import random
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lrb_payload import build_extended, PHY_CODED_S8, MODE_SOS, interval_index_for  # noqa: E402


def make_publisher():
    try:
        from winrt.windows.devices.bluetooth.advertisement import (
            BluetoothLEAdvertisementPublisher, BluetoothLEManufacturerData)
        from winrt.windows.storage.streams import DataWriter
    except ImportError as e:
        print("PyWinRT packages required:\n"
              "  pip install winrt-Windows.Devices.Bluetooth.Advertisement\n"
              "  pip install winrt-Windows.Storage.Streams\n"
              f"({e})")
        return None, None

    def on_status(sender, args):
        print(f"publisher status: {args.status} error={args.error}")

    return BluetoothLEAdvertisementPublisher, BluetoothLEManufacturerData, DataWriter, on_status


def main():
    ap = argparse.ArgumentParser(description="LRB Windows advertiser")
    ap.add_argument("--duration", type=int, default=600)
    ap.add_argument("--interval-ms", type=int, default=10000,
                    help="recorded in the payload flags (the OS controls real interval)")
    ap.add_argument("--message", default="SOS TEST 01")
    ap.add_argument("--lat", type=float, default=None)
    ap.add_argument("--lon", type=float, default=None)
    ap.add_argument("--alt", type=float, default=None)
    ap.add_argument("--seq-start", type=int, default=0)
    args = ap.parse_args()

    # Manufacturer data is written once; the publisher sends it at the
    # OS-chosen interval. Sequence/gps updates would need stop/start cycles —
    # the payload stays static per run (documented limitation).
    payload = build_extended(
        device_id=bytes(range(0xA0, 0xA8)), seq=args.seq_start, battery_pct=255,
        phy=PHY_CODED_S8, mode=MODE_SOS, gps_valid=args.lat is not None,
        encrypted=False, lat=args.lat, lon=args.lon, alt_m=args.alt,
        speed_kmh=None, heading_deg=None, gps_age_s=None,
        ts_unix_s=int(time.time()), message=args.message,
        interval_idx=interval_index_for(args.interval_ms))
    print(f"payload: {len(payload)} bytes  {payload.hex().upper()}")

    result = make_publisher()
    if result is None:
        sys.exit(1)
    PublisherCls, ManufacturerDataCls, DataWriterCls, on_status = result

    md = ManufacturerDataCls()
    md.company_id = 0xFFFF
    w = DataWriterCls()
    for b in payload:
        w.write_byte(b)
    md.data = w.detach_buffer()

    publisher = PublisherCls()
    publisher.advertisement.manufacturer_data.append(md)

    publisher.status_changed += on_status
    publisher.start()
    print(f"advertising for {args.duration}s (OS-controlled interval; 1M PHY unless 24H2+CodedPhy set)")
    try:
        time.sleep(args.duration)
    except KeyboardInterrupt:
        pass
    finally:
        publisher.stop()
        print("publisher stopped")


if __name__ == "__main__":
    main()
