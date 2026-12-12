"""Compatibility entry point for the Windows MSI upgrade test."""

import sys
from pathlib import Path
from runpy import run_path


def main():
    runner = Path(__file__).resolve().parents[4] / "tests/qemu/msi_upgrade.py"
    sys.path.insert(0, str(runner.parent))
    try:
        return run_path(str(runner))["main"]()
    finally:
        sys.path.pop(0)


if __name__ == "__main__":
    raise SystemExit(main())
