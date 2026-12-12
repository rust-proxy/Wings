"""Windows installer, profile validation and headless TUN regressions."""

import json
from pathlib import Path
from uuid import uuid4

from qemu_test import open_guest, profile
from qemu_test.evidence import digest

DEFAULT_TIMEOUT = 1200
DESKTOP = Path(__file__).resolve().parents[2] / "desktop-app"
SCRIPTS = {
    "upgrade": {"check.ps1": DESKTOP / "src/test/windows/msi-upgrade.ps1"},
    "manual": {"check.ps1": Path(__file__).with_name("manual.ps1")},
    "tun": {
        "check.ps1": Path(__file__).with_name("tun.ps1"),
        "manage.ps1": DESKTOP / "src/main/resources/service/manage-windows.ps1",
        "windows.ps1": DESKTOP / "src/test/tun/windows.ps1",
    },
}


def artifacts(case, current, previous):
    files = {**SCRIPTS[case], "current.msi": current}
    if case == "upgrade":
        files["previous.msi"] = previous
    for name, path in files.items():
        if path is None or not path.is_file() or not path.stat().st_size:
            raise ValueError(f"Missing or empty {name}: {path}")
        if name.endswith(".msi") and path.suffix.lower() != ".msi":
            raise ValueError(f"Expected a Wings MSI: {path}")
    if case == "upgrade" and digest(previous) == digest(current):
        raise ValueError("Provide two distinct MSI builds of the same version")
    return files


def verify(case, result):
    if type(result.get("exitcode")) is not int or result["exitcode"] != 0:
        raise ValueError(f"{case} failed: {result.get('err', '')}")
    if f"wings-{case}: ok" not in result.get("out", "").splitlines():
        raise ValueError(f"Missing {case} completion marker")


def execute(guest, case, files, timeout):
    report = {"case": case, "backend": guest.backend, "passed": False, "sha256": {}}
    path = guest.work / "result.json"
    try:
        folder = rf"C:\ProgramData\wings-qa-{uuid4().hex}"
        # Avoid cold-starting PowerShell before the guest has finished booting.
        report["step"] = "mkdir"
        created = guest.execute(
            r"C:\Windows\System32\cmd.exe",
            "/D",
            "/C",
            f"mkdir {folder}",
            timeout=timeout,
        )
        if created.get("exitcode") != 0:
            raise RuntimeError(f"Cannot create guest directory: {created}")
        for name, source in files.items():
            dest = rf"{folder}\{name}"
            sha = report["sha256"][name] = digest(source)
            report["step"] = f"upload {name}"
            guest.upload(source, dest)
            report["step"] = f"verify {name}"
            checked = guest.execute(
                r"C:\Windows\System32\certutil.exe",
                "-hashfile",
                dest,
                "SHA256",
                timeout=timeout,
            )
            if checked.get("exitcode") != 0:
                raise RuntimeError(f"Cannot verify {name}: {checked}")
            if sha not in checked["out"].lower().splitlines():
                raise ValueError(f"Guest hash mismatch for {name}")
        args = ["-Current", rf"{folder}\current.msi"]
        if case == "upgrade":
            args.extend(["-Previous", rf"{folder}\previous.msi"])
        report["step"] = f"run {case}"
        result = guest.execute(
            r"C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe",
            "-NoProfile",
            "-NonInteractive",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            rf"{folder}\check.ps1",
            *args,
            timeout=timeout,
        )
        report.update(result)
        verify(case, result)
        report["step"] = "complete"
        report["passed"] = True
        print(result["out"], flush=True)
    except Exception as error:
        report["error"] = str(error)
        raise
    finally:
        path.write_text(json.dumps(report, indent=2), encoding="utf-8")
        print(path, flush=True)


def run_case(
    case,
    current,
    *,
    previous=None,
    name="windows-x64",
    config=None,
    timeout=DEFAULT_TIMEOUT,
):
    files = artifacts(case, current, previous)
    target = profile(name, config)
    if target.backend != "windows-overlay":
        raise ValueError("Wings Windows tests require a windows-overlay profile")
    with open_guest(target) as guest:
        print(f"Windows guest logs: {guest.work}", flush=True)
        execute(guest, case, files, timeout)
    session = json.loads((guest.work / "session.json").read_text(encoding="utf-8"))
    if session["shutdown"] != "stopped":
        raise ValueError("Guest shutdown was not confirmed")
