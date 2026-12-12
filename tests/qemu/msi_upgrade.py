"""Compatibility CLI for the Windows MSI upgrade regression."""

import argparse
from pathlib import Path

from windows import run_case


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--guest", default="windows-x64")
    parser.add_argument("--config", type=Path, help="qemu-test guest inventory")
    parser.add_argument("previous", type=Path, help="previous Wings MSI")
    parser.add_argument(
        "current", type=Path, help="new Wings MSI with the same version"
    )
    args = parser.parse_args()
    run_case(
        "upgrade",
        args.current,
        previous=args.previous,
        name=args.guest,
        config=args.config,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
