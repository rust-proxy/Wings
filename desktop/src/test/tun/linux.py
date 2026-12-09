"""Run as root: python3 linux.py /absolute/path/to/wings-desktop-core [packaged-Wings].

All links, routes, runtime sockets and service state live in disposable
namespaces. The optional real Compose window test uses DISPLAY and python-xlib.
"""

import json
import os
import pwd
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path


def run(*args, **kwargs):
    return subprocess.run(args, check=True, capture_output=True, **kwargs).stdout


def wait_for(fn, seconds=15):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        value = fn()
        if value:
            return value
        time.sleep(0.1)
    raise AssertionError(f"timeout: {fn}")


if not __debug__:
    raise SystemExit("run without -O to enable regression checks")

if "--isolated" not in sys.argv:
    if os.getuid() != 0:
        raise SystemExit("requires Linux root and /dev/net/tun")
    os.environ["WINGS_PARENT_NETNS"] = os.readlink("/proc/self/ns/net")
    os.environ["WINGS_PARENT_MNTNS"] = os.readlink("/proc/self/ns/mnt")
    os.execvp(
        "unshare",
        [
            "unshare",
            "--mount",
            "--net",
            "--pid",
            "--fork",
            "--mount-proc",
            sys.executable,
            __file__,
            *sys.argv[1:],
            "--isolated",
        ],
    )
# Refuse to touch the system when the inner entry point is invoked directly.
if (
    os.getpid() != 1
    or not os.environ.get("WINGS_PARENT_NETNS")
    or os.readlink("/proc/self/ns/net") == os.environ["WINGS_PARENT_NETNS"]
    or not os.environ.get("WINGS_PARENT_MNTNS")
    or os.readlink("/proc/self/ns/mnt") == os.environ["WINGS_PARENT_MNTNS"]
):
    raise SystemExit("requires isolated network, mount and PID namespaces")
run("mount", "--make-rprivate", "/")
for mount in ("/run", "/var/lib"):
    run("mount", "-t", "tmpfs", "tmpfs", mount)
core = Path(sys.argv[1]).resolve()
ui = Path(sys.argv[2]).resolve() if len(sys.argv) == 4 else None
uid = int(os.environ.get("SUDO_UID", "65534"))
if uid == 0:
    raise SystemExit("a standard desktop user ID is required")
gid = pwd.getpwuid(uid).pw_gid
user = dict(user=uid, group=gid, extra_groups=[])
work = Path("/var/lib/wings-tun")
work.mkdir(mode=0o700)
(work / "owner").write_text(str(uid))
peer = subprocess.Popen(["unshare", "-n", "sleep", "infinity"])
wait_for(
    lambda: os.readlink(f"/proc/{peer.pid}/ns/net") != os.readlink("/proc/self/ns/net")
)
ns = ["nsenter", "-t", str(peer.pid), "-n"]


def ip(*args):
    run("ip", *args)


ip("link", "set", "lo", "up")
ip("link", "add", "eth0", "type", "veth", "peer", "name", "gw")
ip("link", "set", "gw", "netns", str(peer.pid))
for prefix, dev, v4, v6 in [
    ([], "eth0", "10.71.0.2/24", "fd71::2/64"),
    (ns, "gw", "10.71.0.1/24", "fd71::1/64"),
]:
    for args in [
        ("link", "set", dev, "up"),
        ("addr", "add", v4, "dev", dev),
        ("-6", "addr", "add", v6, "dev", dev, "nodad"),
    ]:
        run(*prefix, "ip", *args)
run(*ns, "ip", "link", "set", "lo", "up")
hosts = ["203.0.113.27", "2001:db8:71::27"]
for addr, prefix, gateway in zip(hosts, (32, 128), ("10.71.0.1", "fd71::1")):
    run(*ns, "ip", "addr", "add", f"{addr}/{prefix}", "dev", "lo")
    ip("route", "add", "default", "via", gateway, "dev", "eth0")
echo = """
import socket, sys, threading
def handle(s):
    with s:
        while data := s.recv(4096): s.sendall(data)
def serve(ip, family):
    with socket.socket(family) as s:
        s.bind((ip, 37465))
        s.listen()
        while True: threading.Thread(target=handle,args=(s.accept()[0],),daemon=True).start()
threading.Thread(target=serve,args=(sys.argv[1],socket.AF_INET),daemon=True).start()
serve(sys.argv[2],socket.AF_INET6)
"""
origin = subprocess.Popen([*ns, sys.executable, "-c", echo, *hosts])


def snapshot():
    return [
        run("ip", family, kind, "show")
        for family in ("-4", "-6")
        for kind in ("rule", "route")
    ] + [Path("/etc/resolv.conf").read_bytes()]


profile = 'proxy-groups: [{name: Pick, type: select, proxies: [DIRECT, REJECT]}]\nrules: ["MATCH,Pick"]'


def call(op, **args):
    return json.loads(
        run(
            core,
            "--request",
            input=json.dumps(dict(op=op, **args)).encode(),
            timeout=55,
            **user,
        )
    )


def ok(op, **args):
    reply = call(op, **args)
    assert "ok" in reply, reply
    return reply["ok"]


def transfer(s):
    s.sendall(b"Wings dual-stack echo\n")
    with s.makefile("rb", buffering=0) as reader:
        assert reader.readline() == b"Wings dual-stack echo\n"


def window(home, crash):
    env = dict(os.environ, HOME=str(home), JAVA_TOOL_OPTIONS=f"-Duser.home={home}")
    from Xlib import X, display, protocol

    server = display.Display(os.environ.get("DISPLAY", ":0"))
    app = subprocess.Popen([ui], env=env, **user)
    try:

        def find():
            assert app.poll() is None, "Compose exited before opening its window"

            def search(parent):
                for win in parent.query_tree().children:
                    if win.get_wm_name() == "Wings":
                        pid = win.get_full_property(
                            server.intern_atom("_NET_WM_PID"), X.AnyPropertyType
                        )
                        if (
                            pid
                            and pid.value[0] == app.pid
                            and win.get_attributes().map_state == X.IsViewable
                            and server.intern_atom("WM_DELETE_WINDOW")
                            in (win.get_wm_protocols() or [])
                        ):
                            return win
                    child = search(win)
                    if child:
                        return child

            return search(server.screen().root)

        win = wait_for(find, 40)
        time.sleep(3)
        if crash:
            app.kill()
            assert app.wait(timeout=15) == -signal.SIGKILL
            return
        event = protocol.event.ClientMessage(
            window=win,
            client_type=server.intern_atom("WM_PROTOCOLS"),
            data=(32, [server.intern_atom("WM_DELETE_WINDOW"), X.CurrentTime, 0, 0, 0]),
        )
        win.send_event(event)
        server.flush()
        assert app.wait(timeout=35) == 0
    finally:
        server.close()
        if app.poll() is None:
            app.kill()
            app.wait()


service = subprocess.Popen([core, "--service"])
try:
    wait_for(lambda: Path("/run/wings-tun/control.sock").exists())
    denied = subprocess.run(
        [core, "--request"],
        input=b'{"op":"status"}',
        capture_output=True,
        user=65533,
        group=65533,
        extra_groups=[],
    )
    assert denied.returncode != 0
    time.sleep(1)
    before = snapshot()
    for host in hosts:
        with socket.create_connection((host, 37465), timeout=5) as s:
            transfer(s)
    ip("-4", "rule", "add", "pref", "30421", "lookup", "main")
    occupied = snapshot()
    assert "already in use" in call("start", profile=profile, name="occupied")["error"]
    assert snapshot() == occupied
    ip("-4", "rule", "del", "pref", "30421", "lookup", "main")
    session = ok("start", profile=profile, name="Test.yaml")
    sid = session["id"]
    assert session["supportsOverview"]
    assert "error" in call("overview", id="stale")
    assert "error" in call("start", profile=profile, name="Test.yaml")
    assert "error" in call("stop", id="stale")
    sockets = [socket.create_connection((host, 37465), timeout=5) for host in hosts]
    for host in hosts:
        assert b"WingsTun" in run("ip", "route", "get", host)
    for s in sockets:
        print("Testing TUN echo", s.getpeername(), flush=True)
        try:
            transfer(s)
        except Exception:
            print(run("ss", "-tnp").decode()[:3000], flush=True)
            print(run(*ns, "ss", "-tnp").decode()[:1500], flush=True)
            raise
    stop_io = threading.Event()
    samples = [0, 0]
    failures = []

    def continuous(i, s):
        try:
            while not stop_io.is_set():
                transfer(s)
                samples[i] += 1
                time.sleep(0.03)
        except Exception as error:
            failures.append(error)

    threads = [
        threading.Thread(target=continuous, args=(i, s)) for i, s in enumerate(sockets)
    ]
    for t in threads:
        t.start()
    try:
        wait_for(lambda: ok("overview", id=sid)["downloadTotal"] > 0)
        stats = ok("overview", id=sid)
        assert stats["uploadTotal"] > 0
        assert stats["connectionCount"] >= len(sockets) and stats["memory"] >= 0
        assert "connections" not in stats
        if ui:
            with tempfile.TemporaryDirectory() as tmp:
                os.chown(tmp, uid, gid)
                for crash in (False, True, False):
                    count = samples.copy()
                    window(Path(tmp), crash)
                    assert all(a > b for a, b in zip(samples, count))
                    assert ok("status") == session
        else:
            time.sleep(1)
        assert ok("status") == session
        ok("select", id=sid, group="Pick", name="REJECT")
        assert ok("proxies", id=sid)["proxies"]["Pick"]["now"] == "REJECT"
        for host in hosts:
            try:
                with socket.create_connection((host, 37465), timeout=2) as s:
                    transfer(s)
            except (OSError, AssertionError):
                continue
            raise AssertionError("REJECT permitted new flow")
        ok("select", id=sid, group="Pick", name="DIRECT")
    finally:
        stop_io.set()
        for t in threads:
            t.join(6)
        for s in sockets:
            s.close()
    assert not failures, failures
    assert min(samples) > 0
    ok("stop", id=sid)
    assert snapshot() == before
    next_session = ok("start", profile=profile, name="next")
    assert next_session["id"] != sid and "error" in call("stop", id=sid)
    os.kill(next_session["pid"], signal.SIGKILL)
    wait_for(lambda: ok("status").get("error"))
    assert snapshot() == before
    print(
        "dual-stack TCP samples",
        samples,
        "worker",
        session["pid"],
        "windows closed",
        2 if ui else 0,
        "UI crashes",
        int(bool(ui)),
        "routes/rules/DNS restored",
    )
finally:
    for p in (service, origin, peer):
        p.terminate()
        p.wait(timeout=10)
