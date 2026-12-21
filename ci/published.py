"""Black-box test of the signed APK on the throwaway Actions emulator only."""
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
from queue import Queue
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

PKG = "dev.ross.remote.rc61" if os.environ.get("SIDE_BY_SIDE") == "true" else "dev.ross.remote"
OUT = Path("network")
TOKEN = secrets.token_hex(12)
events = Queue()


class Netflix(BaseHTTPRequestHandler):
    """Test fixture on the emulator's host. No streaming or real Netflix account."""
    calls = []

    def respond(self, code, body=b""):
        self.send_response(code)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        self.calls.append(("GET", self.path))
        # Simulate a TV exposing only the older, singular endpoint.
        if self.path == "/ws/app/Netflix":
            self.respond(200, b"<service><name>Netflix</name><state>running</state></service>")
        else:
            self.respond(404)

    def do_POST(self):
        payload = self.rfile.read(int(self.headers["Content-Length"])).decode()
        assert not self.headers.get("Authorization") and TOKEN not in payload
        self.calls.append(("POST", self.path, payload))
        self.respond(201)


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
            if label == "Stranger Things" and n.get("class") == "android.widget.EditText":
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


def expect(name, start=None):
    action, received, ws = events.get(timeout=12)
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
    line = shell("dumpsys window | grep -m1 'mCurrentFocus=' || true")
    return PKG in line and "LockedRemoteActivity" in line


def check_title():
    # Long press for keyboard search. Exercise the same picker and actual APK transport
    # without depending on a microphone model being present on the CI image.
    x, y = position("Shows")
    shell("input", "swipe", x, y, x, y, 850)
    tap("android.widget.EditText")
    sleep(.65)
    shell("input text Stranger%sThings")
    sleep(1)
    if "mInputShown=true" in shell("dumpsys input_method"):
        shell("input keyevent BACK")
    shot("05-search")
    tap("Stranger Things")
    shot("06-confirm")
    assert not Netflix.calls, Netflix.calls
    tap("Play on TV")
    position("Send again")
    shot("07-title")
    expected = [("GET", "/ws/apps/Netflix"), ("GET", "/ws/app/Netflix"),
                ("POST", "/ws/app/Netflix", "m=https://api-global.netflix.com/catalog/titles/movies/80057281&source_type=4"),
                ("GET", "/ws/app/Netflix")]
    assert Netflix.calls == expected, Netflix.calls
    log("Netflix fixture verified one title POST and the expected read-only probes")
    tap("Close")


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
    with ThreadingHTTPServer(("127.0.0.1", 8080), Netflix) as dial:
        Thread(target=dial.serve_forever, daemon=True).start()
        try:
            check_title()
        finally:
            dial.shutdown()
    tap("Settings")
    tap("Quick access")
    tap("Allow while locked", switch=True)
    tap("Phone volume keys in compact remote", switch=True)
    sleep(.7)
    shot("01-settings")
    tap("Open for this show")
    position("Ready")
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
            # Probe the first focused press independently of the slower accessibility dump.
            deadline = monotonic() + 10
            while not focus():
                assert monotonic() < deadline, "Remote lacks input focus"
                sleep(.1)
            log(f"Remote focus confirmed after {(monotonic()-start)*1000:.0f} ms")
            shell("input keyevent VOLUME_UP")
            expect("KEY_VOLUP", start)
            position("Ready")
            assert focus()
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
                position("Ready")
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
