#!/usr/bin/env python3
"""GS Control bridge: holds the Bluetooth link to a UGREEN PowerRoam station
and serves its state and controls as a web page and a small JSON API on the
local network. No cloud, no account.

The protocol is the one documented in docs/PROTOCOL.md (same as the Android
app). Environment:

  GS_ADDRESS   Bluetooth address of the station (optional; otherwise the first
               device whose name contains "ugreen" or that advertises ABF0)
  GS_BIND      address to listen on (default 0.0.0.0)
  GS_PORT      port (default 8765)
  GS_DATA      folder for the history log (default ~/.local/share/gs-bridge)
"""
import asyncio
import collections
import csv
import json
import logging
import os
import time
from pathlib import Path

from aiohttp import web
from bleak import BleakClient, BleakScanner

HERE = Path(__file__).resolve().parent
SERVICE = "0000abf0-0000-1000-8000-00805f9b34fb"
WRITE_CHAR = "0000abf1-0000-1000-8000-00805f9b34fb"
NOTIFY_CHAR = "0000abf2-0000-1000-8000-00805f9b34fb"

CMD_FAULTS, CMD_SELF_CHECK, CMD_SERIAL, CMD_VERSIONS = 0x01, 0x03, 0x05, 0x06
CMD_TIMES, CMD_AC_POWER, CMD_PORTS, CMD_TOTALS = 0x09, 0x0B, 0x0C, 0x0F
CMD_SCREEN_LIGHT, CMD_SCREEN_TIME, CMD_WORK_MODE, CMD_LAMP = 0x10, 0x11, 0x12, 0x13
CMD_DC_CURRENT, CMD_LOW_ALERT, CMD_SWITCHES, CMD_TIMER = 0x14, 0x15, 0x16, 0x17

# Positions in the 12-byte switches report (cmd 16).
SWITCHES = {
    "quiet": 0, "usb": 2, "dc": 3, "uturbo": 6, "ac": 7,
    "preservation": 8, "lock": 9, "standby": 11,
}
SW_HZ, SW_KEY_BEEP_OFF = 4, 10
# One-byte settings: name -> (command, allowed values).
BYTE_SETTINGS = {
    "mode": (CMD_WORK_MODE, (0, 1, 3)),
    "lamp": (CMD_LAMP, (0, 1, 2, 3, 4)),
    "screen_light": (CMD_SCREEN_LIGHT, (0, 1, 2)),
    "screen_time": (CMD_SCREEN_TIME, (0, 1, 2, 3, 4, 5)),
    "dc_current": (CMD_DC_CURRENT, (0, 1, 2)),
    "low_alert": (CMD_LOW_ALERT, (0, 1, 2)),
}

log = logging.getLogger("gs-bridge")
FAULTS = json.loads((HERE / "faults.json").read_text())


def crc16(data: bytes) -> int:
    crc = 0xFFFF
    for byte in data:
        crc ^= byte
        for _ in range(8):
            crc = (crc >> 1) ^ 0xA001 if crc & 1 else crc >> 1
    return crc


def frame(cmd: int, payload: bytes = b"") -> bytes:
    body = bytes([0xA1, 0xC0, cmd, len(payload) & 0xFF, len(payload) >> 8]) + payload
    crc = crc16(body)
    return b"\x5A\xA5" + body + bytes([crc & 0xFF, crc >> 8])


class Parser:
    """Reassembles frames from notification chunks; drops anything failing its CRC."""

    def __init__(self):
        self.buf = b""

    def feed(self, chunk: bytes):
        b = self.buf + chunk
        out, pos = [], 0
        while True:
            while pos + 1 < len(b) and not (b[pos] == 0x5A and b[pos + 1] == 0xA5):
                pos += 1
            if pos + 7 > len(b):
                break
            n = b[pos + 5] | (b[pos + 6] << 8)
            total = n + 9
            if n > 1024:
                pos += 2
                continue
            if pos + total > len(b):
                break
            want = b[pos + total - 2] | (b[pos + total - 1] << 8)
            if crc16(b[pos + 2:pos + total - 2]) == want:
                out.append((b[pos + 4], b[pos + 7:pos + 7 + n]))
                pos += total
            else:
                pos += 2
        self.buf = b[pos:][-4096:]
        return out


def u16(p: bytes, i: int) -> int:
    return p[i] | (p[i + 1] << 8) if i + 1 < len(p) else 0


class Station:
    """What the station has told us, and the commands that change it."""

    def __init__(self):
        self.s = {}
        self.switches = None
        self.connected = False
        self.address = None
        self.name = None
        self.last_frame = 0.0
        self.note = "Starting"

    def apply(self, cmd: int, p: bytes):
        s = self.s
        self.last_frame = time.time()
        if cmd == CMD_FAULTS:
            codes = [i * 8 + bit + 1 for i in range(len(p)) for bit in range(8) if p[i] & (1 << bit)]
            # The vendor app treats more than three at once as noise.
            s["faults"] = [] if len(codes) > 3 else codes
        elif cmd == CMD_SERIAL:
            text = "".join(chr(c) for c in p if 0x20 <= c < 0x7F)
            s["serial"] = text[15:] if len(text) == 30 else text
            code = text[1:3]
            s["model"] = {"06": "GS600", "12": "GS1200", "22": "GS2200"}.get(code, "PowerRoam")
        elif cmd == CMD_VERSIONS and len(p) >= 18:
            def ver(at):
                return "%d.%d.%d" % (p[at + 2], p[at + 1], p[at])
            v = {"BMU": ver(0), "BMS": ver(6), "Inverter DC": ver(12)}
            if len(p) >= 24:
                v["Inverter AC"] = ver(18)
            s["versions"] = v
        elif cmd == CMD_TIMES and len(p) >= 24:
            s["charge_min"], s["discharge_min"], s["battery"] = u16(p, 19), u16(p, 21), p[23]
        elif cmd == CMD_AC_POWER and len(p) >= 8:
            s["ac_w"] = u16(p, 6)
        elif cmd == CMD_TOTALS and len(p) >= 4:
            s["input_w"], s["output_w"] = u16(p, 0), u16(p, 2)
        elif cmd == CMD_PORTS and len(p) >= 10:
            s["ports_w"] = {"usbc1": u16(p, 2), "usbc2": u16(p, 0), "usba1": u16(p, 6),
                            "usba2": u16(p, 4), "dc": u16(p, 8)}
        elif cmd == CMD_SWITCHES and len(p) >= 12:
            self.switches = bytes(p[:12])
            for name, i in SWITCHES.items():
                s[name] = bool(p[i])
            s["hz"] = 60 if p[SW_HZ] else 50
            s["key_beep"] = not p[SW_KEY_BEEP_OFF]
            s["low_battery_warning"] = bool(p[1])
        elif cmd == CMD_TIMER and len(p) >= 6:
            s["timer_on"] = p[4] > 0 or p[5] > 0
        else:
            for name, (c, _) in BYTE_SETTINGS.items():
                if c == cmd and len(p) >= 1:
                    s[name] = p[0]

    def switch_frame(self, index: int, on: bool) -> bytes:
        """All switches go back at once: the last report minus byte 1, one value changed."""
        if self.switches is None:
            raise ValueError("The station has not reported its switches yet")
        p = bytearray(self.switches)
        p[index] = 1 if on else 0
        del p[1]
        return frame(CMD_SWITCHES, bytes(p))

    def command(self, what: str, value) -> bytes:
        if what in SWITCHES:
            return self.switch_frame(SWITCHES[what], bool(value))
        if what == "key_beep":
            return self.switch_frame(SW_KEY_BEEP_OFF, not bool(value))
        if what == "hz":
            if value not in (50, 60):
                raise ValueError("Frequency is 50 or 60")
            if self.s.get("ac"):
                raise ValueError("Turn the AC output off before changing the frequency")
            return self.switch_frame(SW_HZ, value == 60)
        if what in BYTE_SETTINGS:
            cmd, allowed = BYTE_SETTINGS[what]
            if value not in allowed:
                raise ValueError("%s takes one of %s" % (what, list(allowed)))
            return frame(cmd, bytes([value]))
        if what == "self_check":
            return frame(CMD_SELF_CHECK, b"\x01")
        raise ValueError("Unknown setting: %s" % what)

    def public(self) -> dict:
        s = dict(self.s)
        s["fault_names"] = [
            "F%d %s" % (c, FAULTS[c] if c < len(FAULTS) and FAULTS[c] else "Fault") for c in s.get("faults", [])
        ]
        return {
            "connected": self.connected, "address": self.address, "name": self.name,
            "note": self.note, "age": round(time.time() - self.last_frame, 1) if self.last_frame else None,
            "state": s,
        }


BUCKETS_MS = [10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000, 30000]


class RequestStats:
    """Request counters for the server monitor (GET /__stats, from this machine only)."""

    def __init__(self):
        self.since = time.time()
        self.total = 0
        self.inflight = 0
        self.status = {}
        self.counts = [0] * (len(BUCKETS_MS) + 1)
        self.sum_ms = 0.0
        self.routes = {}

    def add(self, group, status, ms):
        self.total += 1
        self.sum_ms += ms
        cls = "%dxx" % (status // 100)
        self.status[cls] = self.status.get(cls, 0) + 1
        i = next((k for k, b in enumerate(BUCKETS_MS) if ms <= b), len(BUCKETS_MS))
        self.counts[i] += 1
        r = self.routes.setdefault(group, {"n": 0, "sum_ms": 0.0, "max_ms": 0.0})
        r["n"] += 1
        r["sum_ms"] += ms
        r["max_ms"] = max(r["max_ms"], ms)

    def snapshot(self):
        return {"app": "gs-bridge", "pid": os.getpid(), "since": int(self.since * 1000), "buckets_ms": BUCKETS_MS,
                "total": self.total, "inflight": self.inflight, "status": self.status, "counts": self.counts,
                "sum_ms": self.sum_ms, "routes": self.routes}


class Bridge:
    def __init__(self):
        self.stats = RequestStats()
        self.station = Station()
        self.queue: asyncio.Queue = asyncio.Queue()
        self.release_until = 0.0
        self.drop = asyncio.Event()
        self.history = collections.deque(maxlen=2880)  # 24 h at 30 s
        self.data_dir = Path(os.environ.get("GS_DATA", Path.home() / ".local/share/gs-bridge"))
        self.data_dir.mkdir(parents=True, exist_ok=True)

    async def find(self):
        address = os.environ.get("GS_ADDRESS") or self.station.address
        found = await BleakScanner.discover(timeout=8, return_adv=True)
        for dev, adv in found.values():
            name = adv.local_name or dev.name or ""
            if (address and dev.address.upper() == address.upper()) or (
                not os.environ.get("GS_ADDRESS")
                and ("ugreen" in name.lower() or SERVICE in [u.lower() for u in adv.service_uuids])
            ):
                return dev, name
        return None, None

    async def ble_loop(self):
        st = self.station
        while True:
            wait = self.release_until - time.time()
            if wait > 0:
                st.note = "Released for the phone app, back in %d s" % wait
                await asyncio.sleep(min(wait, 5))
                continue
            try:
                st.note = "Looking for the station"
                dev, name = await self.find()
                if dev is None:
                    st.note = "Station not found. Is it on, in range, and not connected to the phone app?"
                    await asyncio.sleep(10)
                    continue
                st.note = "Connecting"
                parser = Parser()
                self.drop.clear()

                def on_data(_, data: bytearray):
                    for cmd, payload in parser.feed(bytes(data)):
                        st.apply(cmd, payload)

                async with BleakClient(dev, disconnected_callback=lambda _: self.drop.set(), timeout=20) as client:
                    await client.start_notify(NOTIFY_CHAR, on_data)
                    st.connected, st.address, st.name = True, dev.address, name
                    st.last_frame = time.time()
                    st.note = "Connected"
                    log.info("connected to %s (%s)", name, dev.address)
                    while not self.queue.empty():
                        self.queue.get_nowait()
                    await self.queue.put(frame(CMD_SERIAL))
                    await self.queue.put(frame(CMD_VERSIONS))
                    while not self.drop.is_set() and time.time() >= self.release_until:
                        try:
                            data = await asyncio.wait_for(self.queue.get(), timeout=1)
                            await client.write_gatt_char(WRITE_CHAR, data, response=False)
                            await asyncio.sleep(0.15)
                        except asyncio.TimeoutError:
                            pass
                        if time.time() - st.last_frame > 45:
                            log.warning("no data for 45 s, reconnecting")
                            break
            except Exception as e:  # Bluetooth errors are many and varied; retry them all
                log.warning("bluetooth: %s", e)
                st.note = "Bluetooth error: %s" % e
            finally:
                if st.connected:
                    log.info("disconnected")
                st.connected = False
            await asyncio.sleep(3)

    async def history_loop(self):
        while True:
            await asyncio.sleep(30)
            s = self.station.s
            if not self.station.connected or "battery" not in s:
                continue
            row = [int(time.time()), s.get("battery"), s.get("input_w", 0), s.get("output_w", 0)]
            self.history.append(row)
            if row[0] % 300 < 30:  # one line every five minutes on disk
                path = self.data_dir / time.strftime("history-%Y-%m.csv")
                new = not path.exists()
                with path.open("a", newline="") as f:
                    w = csv.writer(f)
                    if new:
                        w.writerow(["time", "battery", "input_w", "output_w"])
                    w.writerow([time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(row[0]))] + row[1:])

    # ---- HTTP ----

    async def get_state(self, _):
        return web.json_response(self.station.public())

    async def get_history(self, _):
        return web.json_response(list(self.history))

    async def post_set(self, request):
        if request.content_type != "application/json":
            return web.json_response({"ok": False, "error": "Send JSON"}, status=415)
        body = await request.json()
        if not self.station.connected:
            return web.json_response({"ok": False, "error": "Not connected to the station"}, status=409)
        try:
            data = self.station.command(str(body.get("what")), body.get("value"))
        except ValueError as e:
            return web.json_response({"ok": False, "error": str(e)}, status=400)
        log.info("set %s = %s", body.get("what"), body.get("value"))
        await self.queue.put(data)
        return web.json_response({"ok": True})

    async def post_release(self, request):
        """Let go of the station for a while so the phone app can connect."""
        if request.content_type != "application/json":
            return web.json_response({"ok": False, "error": "Send JSON"}, status=415)
        body = await request.json()
        seconds = max(0, min(int(body.get("seconds", 300)), 3600))
        self.release_until = time.time() + seconds
        log.info("released for %d s", seconds)
        return web.json_response({"ok": True, "seconds": seconds})

    @web.middleware
    async def timing(self, request, handler):
        if request.path == "/__stats":  # the monitor's own reads are not traffic
            return await handler(request)
        t0 = time.perf_counter()
        self.stats.inflight += 1
        status = 500
        try:
            response = await handler(request)
            status = response.status
            return response
        except web.HTTPException as e:
            status = e.status
            raise
        finally:
            self.stats.inflight -= 1
            parts = [x for x in request.path.split("/") if x]
            group = "/" + ("/".join(parts[:2]) if parts[:1] == ["api"] else (parts[0] if parts else ""))
            self.stats.add(group, status, (time.perf_counter() - t0) * 1000)

    async def get_stats(self, request):
        if request.remote not in ("127.0.0.1", "::1"):
            raise web.HTTPNotFound()
        return web.json_response(self.stats.snapshot())

    async def index(self, _):
        return web.FileResponse(HERE / "index.html", headers={"Cache-Control": "no-store"})

    async def run(self):
        app = web.Application(middlewares=[self.timing])
        app.add_routes([
            web.get("/", self.index), web.get("/api/state", self.get_state),
            web.get("/api/history", self.get_history), web.post("/api/set", self.post_set),
            web.post("/api/release", self.post_release), web.get("/__stats", self.get_stats),
        ])
        runner = web.AppRunner(app, access_log=None)
        await runner.setup()
        bind, port = os.environ.get("GS_BIND", "0.0.0.0"), int(os.environ.get("GS_PORT", "8765"))
        await web.TCPSite(runner, bind, port).start()
        log.info("listening on http://%s:%d", bind, port)
        await asyncio.gather(self.ble_loop(), self.history_loop())


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO, format="%(levelname)s %(message)s")
    asyncio.run(Bridge().run())
