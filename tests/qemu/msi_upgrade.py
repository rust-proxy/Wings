"""Check a same-version Wings upgrade on a disposable Windows x64 QGA guest."""

import argparse
import json
import sys
from pathlib import Path

from qemu_test import open_guest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--guest", default="windows-x64")
    parser.add_argument("--config", type=Path, help="qemu-test guest inventory")
    parser.add_argument("previous", type=Path, help="previous Wings MSI")
    parser.add_argument("current", type=Path, help="new Wings MSI with the same version")
    args = parser.parse_args()

    script = Path(__file__).resolve().parents[2] / "desktop/src/test/windows/msi-upgrade.ps1"
    for path in (args.previous, args.current, script):
        if not path.is_file():
            parser.error(f"Missing file: {path}")

    with open_guest(args.guest, config=args.config) as guest:
        print(f"Windows guest logs: {guest.work}", flush=True)
        previous = r"C:\Windows\Temp\previous.msi"
        current = r"C:\Windows\Temp\current.msi"
        check = r"C:\Windows\Temp\msi-upgrade.ps1"
        guest.upload(args.previous, previous)
        guest.upload(args.current, current)
        guest.upload(script, check)
        result = guest.execute(
            r"C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe",
            "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
            "-File", check, "-Previous", previous, "-Current", current,
            timeout=300,
        )
        (guest.work / "result.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
        print(result["out"], end="")
        print(result["err"], end="", file=sys.stderr)
        return result["exitcode"]


if __name__ == "__main__":
    raise SystemExit(main())
