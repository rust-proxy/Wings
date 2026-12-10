"""Check a same-version Wings upgrade on a disposable Windows x64 QGA guest."""

import argparse
import sys
from pathlib import Path
from uuid import uuid4

from qemu_test.dockur import windows_guest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", required=True, type=Path, help="QEMU data root containing machines/x64")
    parser.add_argument("previous", type=Path, help="previous Wings MSI")
    parser.add_argument("current", type=Path, help="new Wings MSI with the same version")
    args = parser.parse_args()

    shared = args.data.resolve() / "machines/x64"
    base = shared / "wintun-qga/qga-base.qcow2"
    script = Path(__file__).with_name("msi-upgrade.ps1")
    for path in (base, args.previous, args.current, script):
        if not path.is_file():
            parser.error(f"Missing file: {path}")

    work = base.parent / "runs" / f"wings-msi-{uuid4().hex}"
    cache = Path.home() / ".cache/wintun-qa/images"
    print(f"Windows guest logs: {work}", flush=True)
    with windows_guest(base, shared, cache, work) as guest:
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
        print(result["out"], end="")
        print(result["err"], end="", file=sys.stderr)
        return result["exitcode"]


if __name__ == "__main__":
    raise SystemExit(main())
