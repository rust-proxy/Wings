import json
from contextlib import contextmanager
from pathlib import Path
from types import SimpleNamespace

import pytest
from qemu_test.evidence import digest

import windows


@pytest.fixture
def builds(tmp_path):
    old, new = tmp_path / "old.msi", tmp_path / "new.msi"
    old.write_bytes(b"previous")
    new.write_bytes(b"current")
    return old, new


def test_upgrade_requires_distinct_installers(builds):
    old, new = builds
    for previous in (None, new, new.with_name("missing.msi")):
        with pytest.raises(ValueError):
            windows.artifacts("upgrade", new, previous)
    assert windows.artifacts("upgrade", new, old)["previous.msi"] == old


@pytest.mark.parametrize("case", ["manual", "tun", "upgrade"])
def test_guest_artifacts_and_markers(case, builds):
    files = windows.artifacts(case, builds[1], builds[0])
    assert ("previous.msi" in files) == (case == "upgrade")
    assert ("manage.ps1" in files) == (case == "tun")
    marker = f"wings-{case}: ok"
    assert marker in files["check.ps1"].read_text(encoding="utf-8")
    windows.verify(case, {"exitcode": 0, "out": f"log\n{marker}\r\n"})
    for invalid in (
        {"exitcode": 0, "out": marker + " extra"},
        {"exitcode": 0, "out": ""},
        {"exitcode": 1, "out": marker},
        {"exitcode": False, "out": marker},
        {"out": marker},
    ):
        with pytest.raises(ValueError):
            windows.verify(case, invalid)


def test_reject_attached_guest(monkeypatch, builds):
    monkeypatch.setattr(windows, "profile", lambda *_: SimpleNamespace(backend="ssh"))
    with pytest.raises(ValueError, match="windows-overlay"):
        windows.run_case("manual", builds[1])


@pytest.mark.parametrize(
    "failure",
    [None, "mkdir", "upload", "hash", "hash_exit", "marker", "timeout", "shutdown"],
)
def test_report_and_shutdown(monkeypatch, builds, tmp_path, failure):
    uploads = {}
    closed = False

    def upload(path, dest):
        if failure == "upload":
            raise ValueError("upload failed")
        uploads[dest] = path

    def execute(*args, timeout):
        assert timeout == 123
        if args[0].endswith("cmd.exe"):
            assert args[1:3] == ("/D", "/C")
            assert args[3].startswith("mkdir ")
            return {"exitcode": int(failure == "mkdir")}
        if args[0].endswith("certutil.exe"):
            assert args[1] == "-hashfile" and args[3] == "SHA256"
            sha = "wrong" if failure == "hash" else digest(uploads[args[2]])
            return {
                "exitcode": int(failure == "hash_exit"),
                "out": f"SHA256\r\n{sha.upper()}\r\n",
            }
        assert len(uploads) == 3
        assert "-Previous" in args
        if failure == "timeout":
            raise TimeoutError("timeout")
        return {
            "exitcode": 0,
            "out": "" if failure == "marker" else "wings-upgrade: ok",
            "err": "",
        }

    @contextmanager
    def opened(target):
        nonlocal closed
        try:
            yield SimpleNamespace(
                work=tmp_path, backend=target.backend, upload=upload, execute=execute
            )
        finally:
            closed = True
            (tmp_path / "session.json").write_text(
                json.dumps(
                    {"shutdown": "unverified" if failure == "shutdown" else "stopped"}
                )
            )

    monkeypatch.setattr(
        windows, "profile", lambda *_: SimpleNamespace(backend="windows-overlay")
    )
    monkeypatch.setattr(windows, "open_guest", opened)

    def run():
        windows.run_case("upgrade", builds[1], previous=builds[0], timeout=123)

    if failure:
        with pytest.raises((ValueError, RuntimeError, TimeoutError)):
            run()
    else:
        run()
    assert closed
    report = json.loads((tmp_path / "result.json").read_text(encoding="utf-8"))
    assert report["case"] == "upgrade"
    assert report["passed"] == (failure in (None, "shutdown"))
    assert report["step"] == {
        "mkdir": "mkdir",
        "upload": "upload check.ps1",
        "hash": "verify check.ps1",
        "hash_exit": "verify check.ps1",
        "timeout": "run upgrade",
        "marker": "run upgrade",
    }.get(failure, "complete")
    if not report["passed"]:
        assert report["error"]


def test_legacy_dependency_matches_project():
    import tomllib

    root = Path(windows.__file__).parent
    project = tomllib.loads((root / "pyproject.toml").read_text(encoding="utf-8"))
    assert (root / "requirements.txt").read_text().strip() in project["project"][
        "dependencies"
    ]
