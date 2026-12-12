import pytest

from windows import run_case


@pytest.mark.parametrize("case", ["upgrade", "manual", "tun"])
def test_windows_desktop(pytestconfig, case):
    options = pytestconfig.option
    run_case(
        case,
        options.current,
        previous=options.previous,
        name=options.profile or options.target,
        config=options.config,
        timeout=options.timeout,
    )
