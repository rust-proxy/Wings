"""Compatibility entry point for the Windows MSI upgrade test."""

from pathlib import Path
from runpy import run_path


def main():
    runner = Path(__file__).resolve().parents[4] / "tests/qemu/msi_upgrade.py"
    return run_path(str(runner))["main"]()


if __name__ == "__main__":
    raise SystemExit(main())
