#!/usr/bin/env python3
"""
LRB payload codec — canonical cross-platform implementation.

This module is the single source of truth for the LRB (Long-Range Beacon)
over-the-air payload format. The Kotlin implementation in LRB-Android
(dev.lrb.beacon.core.LrbPayload) is a byte-for-byte mirror of this file, and
both are validated against the SAME test vectors (see --selftest).

Wire format (manufacturer-specific data, company ID 0xFFFF — the Bluetooth SIG
value reserved for internal use/testing; matches Android & Windows sides):

Legacy frame (27 bytes, fits the 31-octet legacy advertising payload minus the
3-byte AD structure header):
  off  size  field
  0    1     MAGIC0 0x4C ('L')
  1    1     MAGIC1 0x52 ('R')
  2    1     (ver & 0xF)<<4 | (phy & 0x3)<<2 | (mode & 0x3)
  3    1     flags: bit0 GPS_VALID, bit1 ENC, bit2 BATT_CRITICAL,
               bits3..6 INTERVAL_IDX, bit7 reserved(0)
  4    8     device_id (random, persistent)
  12   2     seq, uint16 BE
  14   1     battery_pct (0..100, 255=unknown)
  15   4     latitude  int32 BE = round(deg * 1e7)   (~1.1 cm resolution)
  19   4     longitude int32 BE = round(deg * 1e7)
  23   2     altitude int16 BE (meters, clamp -500..8000; 32767=unknown)
  25   1     speed_kmh uint8 (0..255, 255=unknown)
  26   1     CRC-8 (poly 0x07, init 0x00, no reflection) over bytes 0..25

Extended frame (36..76 bytes, for LE Extended Advertising):
  off  size  field
  0..25      same as legacy through speed
  26   1     heading, degrees/2 (0..179; 255=unknown)
  27   2     gps_age_s uint16 BE (65535=unknown)
  29   4     unix timestamp (s) uint32 BE
  33   1     message length (0..40)
  34   n     message, UTF-8 (n = msg_len)
  34+n 2     CRC-16-CCITT-FALSE (poly 0x1021, init 0xFFFF) over 0..33+n

All multi-byte integers are big-endian.
"""
from __future__ import annotations

import struct
import sys

MANUFACTURER_ID = 0xFFFF
MAGIC0 = 0x4C  # 'L'
MAGIC1 = 0x52  # 'R'
VERSION = 1

# PHY identifier nibble (what the transmitter REQUESTED; the controller may
# override the coding scheme, so receivers must also log the PHY the packet
# was actually received on, e.g. Android ScanResult.getPrimaryPhy()).
PHY_LE_1M = 0
PHY_LE_2M = 1
PHY_CODED_S2 = 2
PHY_CODED_S8 = 3
PHY_NAMES = {0: "LE_1M", 1: "LE_2M", 2: "CODED_S2", 3: "CODED_S8"}

# Beacon mode nibble
MODE_BEACON = 0
MODE_SOS = 1
MODE_RANGE_TEST = 2
MODE_ANNOUNCE = 3
MODE_NAMES = {0: "BEACON", 1: "SOS", 2: "RANGE_TEST", 3: "ANNOUNCE"}

# Beacon intervals (ms) addressable by the 4-bit INTERVAL_IDX in flags
INTERVAL_TABLE_MS = [100, 200, 300, 500, 1000, 2000, 3000, 5000,
                     10000, 15000, 30000, 60000]

FLAG_GPS_VALID = 0x01
FLAG_ENC = 0x02
FLAG_BATT_CRITICAL = 0x04

LEGACY_LEN = 27
EXT_MIN_LEN = 36   # 34 header fields + 0-byte message + 2-byte CRC16
EXT_MAX_LEN = 76   # with a 40-byte message


def crc8(data: bytes) -> int:
    """CRC-8, polynomial 0x07, init 0x00, no reflection, no final XOR."""
    crc = 0
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc << 1) ^ 0x07) & 0xFF if (crc & 0x80) else (crc << 1) & 0xFF
    return crc


def crc16_ccitt(data: bytes) -> int:
    """CRC-16-CCITT-FALSE: poly 0x1021, init 0xFFFF, no reflection, no XOR."""
    crc = 0xFFFF
    for b in data:
        crc ^= b << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x1021) if (crc & 0x8000) else (crc << 1)
            crc &= 0xFFFF
    return crc


def interval_index_for(interval_ms: int) -> int:
    """Nearest index into INTERVAL_TABLE_MS."""
    best, best_d = 0, 10**9
    for i, v in enumerate(INTERVAL_TABLE_MS):
        d = abs(v - interval_ms)
        if d < best_d:
            best, best_d = i, d
    return best


def _pack_common(frame: dict) -> bytearray:
    lat = frame.get("lat")
    lon = frame.get("lon")
    alt = frame.get("alt_m")
    speed = frame.get("speed_kmh")
    flags = 0
    if lat is not None and lon is not None and frame.get("gps_valid", False):
        flags |= FLAG_GPS_VALID
    if frame.get("encrypted", False):
        flags |= FLAG_ENC
    batt = frame.get("battery_pct")
    if batt is not None and batt <= 3:
        flags |= FLAG_BATT_CRITICAL
    idx = frame.get("interval_idx", interval_index_for(10000))
    flags |= (idx & 0x0F) << 3

    buf = bytearray()
    buf.append(MAGIC0)
    buf.append(MAGIC1)
    buf.append(((VERSION & 0xF) << 4) | ((frame.get("phy", PHY_CODED_S8) & 0x3) << 2)
               | (frame.get("mode", MODE_BEACON) & 0x3))
    buf.append(flags & 0xFF)
    dev = frame["device_id"]
    if len(dev) != 8:
        raise ValueError("device_id must be exactly 8 bytes")
    buf.extend(dev)
    buf.extend(struct.pack(">H", frame.get("seq", 0) & 0xFFFF))
    buf.append((batt if batt is not None else 255) & 0xFF)
    if lat is None or lon is None or not frame.get("gps_valid", False):
        buf.extend(struct.pack(">i", 0))
        buf.extend(struct.pack(">i", 0))
    else:
        buf.extend(struct.pack(">i", int(round(lat * 1e7))))
        buf.extend(struct.pack(">i", int(round(lon * 1e7))))
    if alt is None or not frame.get("gps_valid", False):
        buf.extend(struct.pack(">h", 32767))
    else:
        buf.extend(struct.pack(">h", max(-500, min(8000, int(round(alt))))))
    buf.append((speed if speed is not None else 255) & 0xFF)
    return buf


def build_legacy(frame: dict) -> bytes:
    """27-byte legacy-compat frame (1M PHY advertising, 31-octet budget)."""
    buf = _pack_common(frame)
    buf.append(crc8(bytes(buf)))
    assert len(buf) == LEGACY_LEN
    return bytes(buf)


def build_extended(frame: dict) -> bytes:
    """36..76-byte extended frame (LE Extended Advertising, up to 254 B usable)."""
    buf = _pack_common(frame)
    hdg = frame.get("heading_deg")
    buf.append((255 if hdg is None else max(0, min(179, int(round(hdg / 2.0))))) & 0xFF)
    age = frame.get("gps_age_s")
    buf.extend(struct.pack(">H", (65535 if age is None else min(65535, int(age))) & 0xFFFF))
    ts = frame.get("ts_unix_s")
    buf.extend(struct.pack(">I", (0 if ts is None else int(ts) & 0xFFFFFFFF)))
    msg = frame.get("message") or ""
    raw = msg.encode("utf-8")[:40]
    buf.append(len(raw))
    buf.extend(raw)
    buf.extend(struct.pack(">H", crc16_ccitt(bytes(buf))))
    assert EXT_MIN_LEN <= len(buf) <= EXT_MAX_LEN
    return bytes(buf)


def build(frame: dict) -> bytes:
    return build_legacy(frame) if frame.get("legacy", False) else build_extended(frame)


def parse(raw: bytes) -> dict | None:
    """Parse either frame type; returns None if magic or CRC check fails."""
    if not raw or len(raw) < 3 or raw[0] != MAGIC0 or raw[1] != MAGIC1:
        return None
    if len(raw) == LEGACY_LEN:
        body, crc_val, crc_len = raw[:26], raw[26], 8
        if crc8(body) != crc_val:
            return None
        b2 = raw[2]
        flags = raw[3]
        lat_i, lon_i = struct.unpack_from(">ii", raw, 15)
        alt_i, = struct.unpack_from(">h", raw, 23)
        gps_valid = bool(flags & FLAG_GPS_VALID)
        return {
            "kind": "legacy", "version": (b2 >> 4) & 0xF, "phy": (b2 >> 2) & 0x3,
            "mode": b2 & 0x3, "flags": flags,
            "gps_valid": gps_valid, "encrypted": bool(flags & FLAG_ENC),
            "battery_critical": bool(flags & FLAG_BATT_CRITICAL),
            "interval_idx": (flags >> 3) & 0xF,
            "interval_ms": INTERVAL_TABLE_MS[(flags >> 3) & 0xF],
            "device_id": raw[4:12].hex(), "seq": struct.unpack_from(">H", raw, 12)[0],
            "battery_pct": raw[14],
            "lat": lat_i / 1e7 if gps_valid else None,
            "lon": lon_i / 1e7 if gps_valid else None,
            "alt_m": float(alt_i) if gps_valid and alt_i != 32767 else None,
            "speed_kmh": raw[25] if raw[25] != 255 else None,
            "heading_deg": None, "gps_age_s": None, "ts_unix_s": None,
            "message": None, "crc_ok": True, "crc_bits": 8, "payload_len": len(raw),
        }
    if len(raw) >= EXT_MIN_LEN:
        body, crc_val = raw[:-2], struct.unpack_from(">H", raw, len(raw) - 2)[0]
        if crc16_ccitt(body) != crc_val:
            return None
        b2 = raw[2]
        flags = raw[3]
        lat_i, lon_i = struct.unpack_from(">ii", raw, 15)
        alt_i, = struct.unpack_from(">h", raw, 23)
        hdg = raw[26]
        age, ts = struct.unpack_from(">H", raw, 27)[0], struct.unpack_from(">I", raw, 29)[0]
        mlen = raw[33]
        if len(raw) != 34 + mlen + 2:
            return None
        msg = raw[34:34 + mlen].decode("utf-8", errors="replace") if mlen else None
        gps_valid = bool(flags & FLAG_GPS_VALID)
        return {
            "kind": "extended", "version": (b2 >> 4) & 0xF, "phy": (b2 >> 2) & 0x3,
            "mode": b2 & 0x3, "flags": flags,
            "gps_valid": gps_valid, "encrypted": bool(flags & FLAG_ENC),
            "battery_critical": bool(flags & FLAG_BATT_CRITICAL),
            "interval_idx": (flags >> 3) & 0xF,
            "interval_ms": INTERVAL_TABLE_MS[(flags >> 3) & 0xF],
            "device_id": raw[4:12].hex(), "seq": struct.unpack_from(">H", raw, 12)[0],
            "battery_pct": raw[14],
            "lat": lat_i / 1e7 if gps_valid else None,
            "lon": lon_i / 1e7 if gps_valid else None,
            "alt_m": float(alt_i) if gps_valid and alt_i != 32767 else None,
            "speed_kmh": raw[25] if raw[25] != 255 else None,
            "heading_deg": hdg * 2.0 if hdg != 255 else None,
            "gps_age_s": age if age != 65535 else None,
            "ts_unix_s": ts if ts else None,
            "message": msg, "crc_ok": True, "crc_bits": 16, "payload_len": len(raw),
        }
    return None


# ---------------------------------------------------------------------------
# Shared cross-platform test vectors (identical values asserted in Kotlin).
# ---------------------------------------------------------------------------
def _vectors() -> list[dict]:
    base = dict(device_id=bytes.fromhex("0102030405060708"), seq=1, battery_pct=76,
                lat=12.9715987, lon=77.5945627, alt_m=920, speed_kmh=3,
                heading_deg=90.0, gps_age_s=2, ts_unix_s=1765500000,
                message="SOS TEST 01", phy=PHY_CODED_S8, mode=MODE_SOS,
                gps_valid=True, encrypted=False)
    v1 = dict(base); v1["interval_idx"] = interval_index_for(10000)
    v2 = dict(base); v2["legacy"] = True
    v3 = dict(base); v3.update(lat=None, lon=None, alt_m=None, gps_valid=False,
                               battery_pct=255, message="", interval_idx=0)
    return [v1, v2, v3]


def selftest() -> bool:
    for i, v in enumerate(_vectors()):
        built = build(dict(v))
        back = parse(built)
        if back is None:
            print(f"vector {i}: FAIL (parse returned None)")
            return False
        for key, want in (("device_id", v["device_id"].hex()), ("seq", v["seq"]),
                          ("battery_pct", v["battery_pct"]), ("mode", v["mode"]),
                          ("phy", v["phy"])):
            if back[key] != want:
                print(f"vector {i}: field {key} {back[key]!r} != {want!r}")
                return False
        if v.get("gps_valid") and (abs(back["lat"] - v["lat"]) > 1e-7
                                   or abs(back["lon"] - v["lon"]) > 1e-7):
            print(f"vector {i}: gps mismatch")
            return False
    print("lrb_payload selftest: OK")
    return True


def print_vectors() -> None:
    for i, v in enumerate(_vectors()):
        built = build(dict(v))
        kind = "legacy27" if len(built) == LEGACY_LEN else "extended"
        crc8_v = crc8(built[:26])
        crc16_v = struct.unpack_from(">H", built, len(built) - 2)[0]
        print(f"vector[{i}] kind={kind} len={len(built)}")
        print(f"  hex    = {built.hex().upper()}")
        print(f"  crc8   = 0x{crc8_v:02X}")
        print(f"  crc16  = 0x{crc16_v:04X}")


if __name__ == "__main__":
    if "--vectors" in sys.argv:
        print_vectors()
    else:
        sys.exit(0 if selftest() else 1)
