"""Authorize only the installed debug app in the pinned KernelSU Manager on the CI AVD."""

import re
import time
import xml.etree.ElementTree as ET

MANAGER = "me.weishu.kernelsu"


def screen(shell):
    path = "/data/local/tmp/ksu-profile.xml"
    shell("uiautomator", "dump", path)
    return ET.fromstring(shell("cat", path))


def find(tree, text):
    return next((n for n in tree.iter("node") if n.get("package") == MANAGER
                 and text in (n.get("text"), n.get("content-desc"))), None)


def tap(shell, node):
    x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    shell("input", "tap", str((x + right) // 2), str((y + bottom) // 2))


def authorize(device, apk, package, abi):
    shell = device.shell
    device.install(apk, "--abi", abi)
    shell("wm", "size", "1080x2400")
    shell("wm", "density", "420")
    shell("am", "start", "-W", "-n", f"{MANAGER}/.ui.MainActivity")
    deadline = time.monotonic() + 90
    while time.monotonic() < deadline:
        tree = screen(shell)
        if find(tree, "Working") is not None:
            tap(shell, find(tree, "Superuser"))
            break
    else:
        raise RuntimeError("KernelSU Manager did not report a working kernel module")

    # The pinned manager exposes search results to accessibility even when its
    # Superuser list is missing from the tree. Select the package by its label.
    while time.monotonic() < deadline:
        tree = screen(shell)
        if find(tree, "App Profile") is not None:
            if find(tree, package) is None:
                raise RuntimeError("Unexpected package on the KernelSU grant screen")
            switches = tree.findall(f".//node[@package='{MANAGER}'][@checkable='true']")
            if len(switches) != 1:
                raise RuntimeError("Unexpected KernelSU profile controls")
            if switches[0].get("checked") != "true":
                tap(shell, switches[0])
            break
        row = tree.find(f".//node[@package='{MANAGER}'][@class='android.widget.TextView'][@text='{package}']")
        if row is not None:
            tap(shell, row)
            continue
        query = tree.find(f".//node[@package='{MANAGER}'][@class='android.widget.EditText']")
        if query is None:
            # Open the search bar on the fixed 1080x2400, 420 dpi test display.
            shell("input", "tap", "400", "465")
        elif not query.get("text"):
            shell("input", "text", package)
    else:
        raise RuntimeError("Wings profile did not open")
