#!/usr/bin/env python3
"""PyInstaller entry point for the LRB Ground Station (Tk GUI by default,
--console for the headless logger, --selftest for the wire-format proof)."""
import sys

from lrb_station import main

if __name__ == "__main__":
    sys.exit(main())
