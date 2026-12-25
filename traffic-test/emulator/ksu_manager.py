"""Authorize only the installed debug app in the pinned KernelSU Manager on the CI AVD."""

import re
import time

from clash_ui import read_window

MANAGER = "me.weishu.kernelsu"


def find(tree, text):
    return next((n for n in tree.iter("node") if n.get("package") == MANAGER
                 and text in (n.get("text"), n.get("content-desc"))), None)


def tap(shell, node):
    x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    shell("input", "tap", str((x + right) // 2), str((y + bottom) // 2))


def summarize_tree(tree):
    if tree is None:
        return "no window tree"
    packages = sorted({n.get("package") for n in tree.iter("node") if n.get("package")})
    labels = []
    for n in tree.iter("node"):
        if n.get("package") != MANAGER:
            continue
        text = (n.get("text") or n.get("content-desc") or "").strip()
        cls = (n.get("class") or "").rsplit(".", 1)[-1]
        if text or cls == "EditText" or n.get("checkable") == "true":
            labels.append(f"{cls}({text!r},focused={n.get('focused')},checked={n.get('checked')})")
        if len(labels) >= 20:
            break
    return f"packages={packages}, manager_nodes={labels}"


def clear_text(shell, length):
    count = max(1, min(length + 4, 64))
    shell("input", "keyevent", "KEYCODE_MOVE_END", *(["KEYCODE_DEL"] * count))


def authorize(device, apk, package, abi):
    shell = device.shell
    device.install(apk, "--abi", abi)
    shell("wm", "size", "1080x2400")
    shell("wm", "density", "420")
    shell("am", "start", "-W", "-n", f"{MANAGER}/.ui.MainActivity")

    deadline = time.monotonic() + 120
    working_seen = False
    query_matched_since = None
    last_tree = None

    while time.monotonic() < deadline:
        try:
            tree = read_window(shell)
        except RuntimeError:
            time.sleep(0.5)
            continue
        last_tree = tree

        # Ensure KernelSU Manager is in the foreground.
        if not any(n.get("package") == MANAGER for n in tree.iter("node")):
            shell("wm", "dismiss-keyguard")
            shell("am", "start", "-n", f"{MANAGER}/.ui.MainActivity")
            time.sleep(0.8)
            continue

        if not working_seen:
            if find(tree, "Working") is not None:
                working_seen = True
            else:
                time.sleep(0.5)
                continue

        if find(tree, "App Profile") is not None:
            if find(tree, package) is None:
                raise RuntimeError(f"Unexpected package on the KernelSU grant screen ({summarize_tree(tree)})")
            switches = tree.findall(f".//node[@package='{MANAGER}'][@checkable='true']")
            if len(switches) != 1:
                time.sleep(0.4)
                continue
            if switches[0].get("checked") == "true":
                return
            tap(shell, switches[0])
            time.sleep(0.6)
            continue

        # Still on the Home tab (e.g., initial Superuser tap dropped during cold-boot layout).
        if find(tree, "Working") is not None:
            query_matched_since = None
            superuser = find(tree, "Superuser")
            if superuser is not None:
                tap(shell, superuser)
            time.sleep(0.8)
            continue

        # The pinned manager exposes search results to accessibility even when its
        # Superuser list is missing from the tree. Select the package by its label.
        row = tree.find(f".//node[@package='{MANAGER}'][@class='android.widget.TextView'][@text='{package}']")
        if row is not None:
            tap(shell, row)
            time.sleep(0.8)
            continue

        query = tree.find(f".//node[@package='{MANAGER}'][@class='android.widget.EditText']")
        if query is None:
            query_matched_since = None
            search_btn = find(tree, "Search")
            if search_btn is not None:
                tap(shell, search_btn)
            else:
                # Open the search bar on the fixed 1080x2400, 420 dpi test display.
                shell("input", "tap", "400", "465")
            time.sleep(0.8)
            continue

        current = (query.get("text") or "").strip()
        if current == package:
            now = time.monotonic()
            if query_matched_since is None:
                query_matched_since = now
            elif now - query_matched_since > 12:
                # If the app list had not finished loading when search opened, back out to reload.
                query_matched_since = None
                shell("input", "keyevent", "KEYCODE_BACK")
                time.sleep(0.8)
                continue
            time.sleep(0.6)
            continue

        query_matched_since = None
        if query.get("focused") != "true":
            tap(shell, query)
            time.sleep(0.4)
            continue
        if current:
            clear_text(shell, len(current))
            time.sleep(0.4)
            continue
        shell("input", "text", package)
        time.sleep(1.0)

    if not working_seen:
        raise RuntimeError(f"KernelSU Manager did not report a working kernel module ({summarize_tree(last_tree)})")
    raise RuntimeError(f"Wings profile did not open ({summarize_tree(last_tree)})")
