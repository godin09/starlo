"""Wallpaper transfer from the phone app to the car (see PHONE_APP_WALLPAPER.md).

Shared by the Pi receiver (wallpaper_receiver.py) and the Windows test sender
(tools/send_wallpaper.py), so both follow exactly the same rules.

Packet = 12-byte header + payload, the same framing the Visteon backend already
uses for navigation (backend-gateway/src/ble_packet_codec.h):

    byte 0      version  = 1
    byte 1      type     = 6 (wallpaper)
    bytes 2-5   id       uint32 little-endian, new number for every picture
    bytes 6-7   index    uint16 little-endian, 0 .. count-1
    bytes 8-9   count    uint16 little-endian, total packets incl. index 0
    bytes 10-11 length   uint16 little-endian, payload bytes in this packet

Packet 0 payload: UTF-8 JSON {"name": "Beach", "size": <jpeg bytes>, "crc32": <uint>}
Packets 1..count-1: the JPEG bytes in order.
"""
import json, os, pathlib, re, struct, time, zlib

VERSION, TYPE = 1, 6
HEADER = struct.Struct("<BBIHHH")      # 12 bytes
MAX_PACKET = 512                       # BLE attribute limit
MAX_JPEG = 400 * 1024                  # phone must resize to 1024x600 first
MAX_NAME = 40
MAX_PICTURES = 30                      # folder full -> "storage_full"
TIMEOUT_S = 60                         # no packet for this long -> "timeout"
STATUS_FILE = ".transfer.json"         # read by the cockpit UI (src/ui_settings.h)


def frame(jpeg, name, msg_id, chunk=170):
    """Packets the phone app writes, in order. chunk = payload bytes per packet
    (MTU - 3 - 12; 170 fits the common 185 MTU)."""
    head = json.dumps({"name": name, "size": len(jpeg), "crc32": zlib.crc32(jpeg)},
                      separators=(",", ":")).encode()
    parts = [head] + [jpeg[i:i + chunk] for i in range(0, len(jpeg), chunk)]
    return [HEADER.pack(VERSION, TYPE, msg_id, i, len(parts), len(p)) + p for i, p in enumerate(parts)]


def clean_name(name):
    name = re.sub(r"[^A-Za-z0-9 _-]", "", str(name or "")).strip()[:MAX_NAME]
    return name or "Phone picture"


class Failed(Exception):
    """reason is one of: bad_packet, bad_header, too_large, checksum, not_jpeg,
    timeout, storage_full"""
    def __init__(self, reason):
        super().__init__(reason)
        self.reason = reason


class Receiver:
    """Feeds packets in, saves the finished JPEG into `folder`, and keeps
    folder/.transfer.json up to date for the UI. One picture at a time;
    a packet with a new id starts over."""

    def __init__(self, folder):
        self.folder = pathlib.Path(folder)
        self.folder.mkdir(parents=True, exist_ok=True)
        self.reset()

    def reset(self):
        self.id = None
        self.count = 0
        self.head = None
        self.parts = {}
        self.got_bytes = 0
        self.last = 0.0

    def status(self, state, **extra):
        data = {"id": self.id, "state": state, "at": int(time.time())}
        if self.head:
            data.update(name=self.head["name"], total=self.head["size"])
        data["received"] = self.got_bytes
        data.update(extra)
        tmp = self.folder / (STATUS_FILE + ".tmp")
        tmp.write_text(json.dumps(data))
        os.replace(tmp, self.folder / STATUS_FILE)
        return data

    def fail(self, reason):
        data = self.status("failed", reason=reason)
        self.reset()
        return data

    def check_timeout(self):
        """Call about once a second; returns the failed status on timeout."""
        if self.id is not None and time.time() - self.last > TIMEOUT_S:
            return self.fail("timeout")
        return None

    def feed(self, packet):
        """Returns a status dict to report back (progress every 32 packets,
        saved, failed) or None."""
        try:
            return self._feed(bytes(packet))
        except Failed as e:
            return self.fail(e.reason)

    def _feed(self, packet):
        if not HEADER.size < len(packet) <= MAX_PACKET:
            raise Failed("bad_packet")
        version, kind, msg_id, index, count, length = HEADER.unpack_from(packet)
        payload = packet[HEADER.size:]
        if version != VERSION or kind != TYPE or length != len(payload) or not 2 <= count <= 8192 or index >= count:
            raise Failed("bad_packet")
        if msg_id != self.id:
            if index != 0:
                return None                      # stray packet of an old picture
            self.reset()
            self.id, self.count = msg_id, count
        elif count != self.count:
            raise Failed("bad_packet")
        self.last = time.time()
        if index in self.parts:
            return None                          # repeated write, ignore
        if index == 0:
            self._header(payload)
        else:
            self.got_bytes += len(payload)
            if self.got_bytes > MAX_JPEG:
                raise Failed("too_large")
        self.parts[index] = payload
        if len(self.parts) == self.count:
            return self._finish()
        if self.head and (len(self.parts) == 1 or len(self.parts) % 32 == 0):
            return self.status("receiving")
        return None

    def _header(self, payload):
        try:
            head = json.loads(payload.decode("utf-8"))
            size, crc = int(head["size"]), int(head["crc32"])
        except (ValueError, KeyError, TypeError, UnicodeDecodeError):
            raise Failed("bad_header")
        if not 0 < size <= MAX_JPEG:
            raise Failed("too_large")
        if len([p for p in self.folder.iterdir() if p.suffix.lower() in (".jpg", ".jpeg", ".png", ".webp")]) >= MAX_PICTURES:
            raise Failed("storage_full")
        self.head = {"name": clean_name(head.get("name")), "size": size, "crc32": crc & 0xFFFFFFFF}

    def _finish(self):
        if self.head is None:
            raise Failed("bad_header")
        jpeg = b"".join(self.parts[i] for i in range(1, self.count))
        if len(jpeg) != self.head["size"] or zlib.crc32(jpeg) != self.head["crc32"]:
            raise Failed("checksum")
        if not (jpeg[:3] == b"\xff\xd8\xff" and jpeg[-2:] == b"\xff\xd9"):
            raise Failed("not_jpeg")
        target = self.folder / (self.head["name"] + ".jpg")
        n = 2
        while target.exists():
            target = self.folder / f"{self.head['name']} {n}.jpg"
            n += 1
        tmp = self.folder / ".incoming.part"
        tmp.write_bytes(jpeg)
        os.replace(tmp, target)
        data = self.status("saved", file=target.name)
        self.reset()
        return data
