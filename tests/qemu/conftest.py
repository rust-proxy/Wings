from pathlib import Path

import pytest

from windows import DEFAULT_TIMEOUT


def pytest_addoption(parser):
    group = parser.getgroup("Wings guests")
    group.addoption("--target", choices=["windows-x64"])
    group.addoption("--profile", help="qemu-test profile, defaults to the target")
    group.addoption("--config", type=Path, help="qemu-test inventory")
    group.addoption("--previous", type=Path, help="previous MSI for upgrade only")
    group.addoption("--current", type=Path, help="current Wings MSI")
    group.addoption(
        "--timeout",
        type=int,
        default=DEFAULT_TIMEOUT,
        help="guest command timeout (seconds)",
    )


@pytest.hookimpl(trylast=True)
def pytest_collection_modifyitems(config, items):
    target = config.getoption("--target")
    guests = [item for item in items if item.path.parent.name == "guest"]
    if guests and not target:
        raise pytest.UsageError("Choose --target windows-x64 to run guest tests.")
    if target and not guests:
        raise pytest.UsageError("Select guest/ when using --target.")
    if config.getoption("--timeout") <= 0:
        raise pytest.UsageError("--timeout must be positive.")
    if guests and not config.option.collectonly:
        if not config.option.current:
            raise pytest.UsageError("Pass --current with the new Wings MSI.")
        if not config.option.previous and any(
            item.callspec.params["case"] == "upgrade" for item in guests
        ):
            raise pytest.UsageError(
                "Pass --previous for upgrade or select -k 'not upgrade'."
            )
