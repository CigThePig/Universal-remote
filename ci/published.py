"""Black-box test of the signed APK on the throwaway Actions emulator only."""
from http import HTTPStatus
import json
import os
from pathlib import Path
from queue import Empty, Queue
import re
import secrets
import ssl
import subprocess
from tempfile import TemporaryDirectory
from threading import Thread
from time import monotonic, sleep
from urllib.parse import parse_qs, urlsplit
import xml.etree.ElementTree as ET

from websockets.exceptions import ConnectionClosed
from websockets.sync.server import serve

PKG = "dev.ross.remote.rc5"
OUT = Path("network")
TOKEN = secrets.token_hex(12)
events = Queue()


def probe(ws, request):
    if request.path == "/api/v2/":
        return ws.respond(HTTPStatus.OK, json.dumps({
            "name": "Living room", "id": "demo",
            "device": {"modelName": "UN55NU7100", "OS": "Tizen", "TokenAuthSupport": True},
        }))


def television(ws):
    request = urlsplit(ws.request.path)
    assert request.path == "/api/v2/channels/samsung.remote.control"
    token = parse_qs(request.query).get("token")
    if token and token != [TOKEN]:
        events.put(("bad token", monotonic(), ws))
        return
    ws.send(json.dumps({"event": "ms.channel.connect", "data": {"token": TOKEN}}))
    events.put(("resume" if token else "pair", monotonic(), ws))
    try:
        for data in ws:
            msg = json.loads(data)
            assert msg["method"] == "ms.remote.control"
            assert msg["params"]["Cmd"] == "Click"
            events.put((msg["params"]["DataOfCmd"], monotonic(), ws))
    except ConnectionClosed:
        pass
    finally:
        events.put(("closed", monotonic(), ws))


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=30).decode().strip()


def shell(*args):
    return adb("shell", *map(str, args))


def shot(name):
    (OUT / (name + ".png")).write_bytes(subprocess.check_output(
        ["adb", "exec-out", "screencap", "-p"], timeout=15))


def position(label, switch=False):
    # Use the actual Compose accessibility bounds, including the switch next to its label.
    for _ in range(4):
        sleep(.6)
        if "dumped" not in shell("uiautomator dump /sdcard/view.xml"):
            continue
        nodes = list(ET.fromstring(shell("cat /sdcard/view.xml")).iter("node"))
        def center(n):
            l, t, r, b = map(int, re.findall(r"\d+", n.get("bounds")))
            return (l+r)//2, (t+b)//2
        for n in nodes:
            if n.get("package") != PKG or label not in [*n.get("text", "").splitlines(), n.get("content-desc"), n.get("class")]:
                continue
            x, y = center(n)
            if not switch:
                return x, y
            for other in nodes:
                ox, oy = center(other)
                if other.get("checkable") == "true" and ox > x and abs(oy-y) < 50:
                    assert other.get("checked") == "false"
                    return ox, oy
    raise AssertionError("Missing control: " + label)


def tap(label, switch=False):
    shell("input", "tap", *position(label, switch))


def expect(name, start=None, timeout=12):
    action, received, ws = events.get(timeout=timeout)
    assert name == action, (name, action)
    elapsed = "" if start is None else f" after {(received-start)*1000:.0f} ms"
    log(name + elapsed)
    return ws


def log(message):
    print(message)
    with (OUT / "events.txt").open("a") as f:
        print(message, file=f)


def locked():
    line = next((s for s in shell("dumpsys trust").splitlines() if "deviceLocked=" in s), "")
    assert re.search(r"deviceLocked=(1|true)\b", line, re.I), line
    log("PIN locked")


def focus():
    line = shell("dumpsys window | grep -m1 'mCurrentFocus='")
    log(line)
    return PKG in line and "LockedRemoteActivity" in line


def exercise():
    adb("install", "published.apk")
    shell("pm grant", PKG, "android.permission.ACCESS_LOCAL_NETWORK")
    shell("settings put secure lock_screen_lock_after_timeout 0")
    assert "error" not in shell("locksettings set-pin 4286").lower()
    shell("am start -W -n", PKG + "/dev.ross.remote.MainActivity")
    tap("Enter IP address")
    tap("android.widget.EditText")
    sleep(.5)
    shell("input text 10.0.2.2")
    if "mInputShown=true" in shell("dumpsys input_method"):
        shell("input keyevent BACK")
    tap("Connect")
    expect("pair")
    tap("Settings")
    tap("Quick access")
    tap("Allow while locked", switch=True)
    tap("Phone volume keys in compact remote", switch=True)
    sleep(.7)
    shot("01-settings")
    tap("Open for this show")
    mute = position("Mute")
    pause = position("Pause")
    shot("02-open")
    recorder = subprocess.Popen(["adb", "shell", "screenrecord", "--time-limit", "70",
                                 "--bit-rate", "3000000", "/sdcard/wake.mp4"])
    try:
        sleep(1)
        for cycle in range(1, 4):
            log(f"Cycle {cycle}")
            shell("input keyevent SLEEP")
            expect("closed")
            sleep(1)
            locked()
            start = monotonic()
            shell("input keyevent WAKEUP")
            ws = expect("resume", start)
            # Probe the wake transition separately. A TLS handshake can precede focus.
            target = monotonic() + .65
            focus()
            sleep(max(0, target - monotonic()))
            log(f"Early volume up probe at {(monotonic()-start)*1000:.0f} ms")
            shell("input keyevent VOLUME_UP")
            try:
                expect("KEY_VOLUP", start, timeout=1.5)
            except Empty:
                log("Early volume up did not reach TV")
                shot(f"early-{cycle}")
            # Require delivery on every cycle once the user sees the connected remote.
            position("Connected")
            assert focus(), "Remote lacks input focus"
            pressed = monotonic()
            shell("input keyevent VOLUME_DOWN")
            expect("KEY_VOLDOWN", pressed)
            locked()
            if cycle == 1:
                shot("03-awake")
                pressed = monotonic()
                shell("input", "tap", *mute)
                expect("KEY_MUTE", pressed)
                sleep(.6)
            if cycle == 2:
                log("TV drops the connection")
                ws.close()
                expect("closed")
                expect("resume")
                position("Connected")
                pressed = monotonic()
                shell("input", "tap", *pause)
                expect("KEY_PAUSE", pressed)
                locked()
            sleep(1)
        shell("input keyevent BACK")
        expect("closed")
        sleep(1)
        locked()
        shot("04-closed")
        shell("input keyevent VOLUME_DOWN")
        sleep(2)
        assert events.empty(), "Unexpected TV traffic after closing"
        log("No TV command after closing")
    finally:
        shell("pkill -INT -x screenrecord || true")
        recorder.wait(timeout=12)
        adb("pull", "/sdcard/wake.mp4", str(OUT / "wake.mp4"))


if __name__ == "__main__":
    if os.environ.get("GITHUB_ACTIONS") != "true" or not adb("get-serialno").startswith("emulator-"):
        raise SystemExit("Only run on a disposable CI emulator")
    OUT.mkdir(exist_ok=True)
    with TemporaryDirectory() as tmp:
        key, cert = tmp + "/key", tmp + "/cert"
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                        "-days", "1", "-subj", "/CN=TV", "-keyout", key, "-out", cert],
                       check=True, stderr=subprocess.DEVNULL)
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(cert, key)
        with serve(television, "127.0.0.1", 8002, ssl=tls, process_request=probe) as server:
            Thread(target=server.serve_forever, daemon=True).start()
            try:
                exercise()
            except Exception:
                shot("failure")
                (OUT / "last-view.xml").write_text(shell("cat /sdcard/view.xml || true"))
                (OUT / "lock.txt").write_text(shell("dumpsys trust"))
                raise
