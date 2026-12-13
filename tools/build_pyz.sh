#!/usr/bin/env bash
# Build LRB-GroundStation.pyz — a SOURCES-ONLY zipapp of the Windows ground
# station. It requires `pip install bleak` on the target machine (Windows +
# Python 3.11+): native .pyd dependencies cannot be loaded from inside a zip,
# so vendoring wheels would produce a broken artifact — the single-file EXE
# built by CI (PyInstaller) is the fully-bundled variant.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
WIN="$HERE/../LRB-Windows"
BUILD=/tmp/lrb_pyz_build
rm -rf "$BUILD" && mkdir -p "$BUILD/pkg" "$WIN/dist"

echo "[1/3] staging LRB sources (no deps — see header)"
cp "$WIN/lrb_payload.py" "$WIN/lrb_station.py" "$WIN/lrb_logger.py" \
   "$WIN/windows_advertiser.py" "$WIN/__main__.py" "$BUILD/pkg/"

echo "[2/3] wire-format selftest inside the staged tree"
python3 "$BUILD/pkg/lrb_station.py" --selftest

echo "[3/3] zipapp"
python3 -m zipapp "$BUILD/pkg" -o "$WIN/dist/LRB-GroundStation.pyz" \
    -p "/usr/bin/env python3" --compress
ls -la "$WIN/dist/"
echo "PYZ-DONE"
