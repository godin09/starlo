#!/usr/bin/env python3
"""Pi side of "send a wallpaper from the phone app" (PHONE_APP_WALLPAPER.md).

Adds one small BLE GATT service next to the Visteon backend's own service.
The backend keeps advertising; the phone finds this service on the same
connection. Pictures are saved to ~/Pictures/Visteon, where the cockpit UI
lists them under Settings > Background, and progress goes to
~/Pictures/Visteon/.transfer.json, which the UI shows.

    sudo apt install python3-dbus python3-gi
    python3 wallpaper_receiver.py [--folder ~/Pictures/Visteon]

Runs as a normal user (see visteon-wallpaper.service). Writes need an
encrypted (paired) link, like the backend's navigation characteristics.
"""
import argparse, json, os, pathlib, sys

import dbus
import dbus.mainloop.glib
import dbus.service
from gi.repository import GLib

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from wallpaper_protocol import Receiver

BLUEZ = "org.bluez"
GATT_MANAGER = "org.bluez.GattManager1"
OM = "org.freedesktop.DBus.ObjectManager"
PROPS = "org.freedesktop.DBus.Properties"
SUFFIX = "-9b3d-4fa2-8c1e-6d5b02a10001"          # same base as the backend's UUIDs
SERVICE_UUID = "7f510020" + SUFFIX
CHAR_UUID = "7f510006" + SUFFIX                   # type 6 = wallpaper
ROOT = "/com/visteon/wallpaper"


class Application(dbus.service.Object):
    def __init__(self, bus, service):
        super().__init__(bus, ROOT)
        self.service = service

    @dbus.service.method(OM, out_signature="a{oa{sa{sv}}}")
    def GetManagedObjects(self):
        return {
            self.service.path: {"org.bluez.GattService1": self.service.props()},
            self.service.char.path: {"org.bluez.GattCharacteristic1": self.service.char.props()},
        }


class Service(dbus.service.Object):
    def __init__(self, bus, receiver):
        self.path = ROOT + "/service0"
        super().__init__(bus, self.path)
        self.char = WallpaperCharacteristic(bus, self.path + "/char0", self.path, receiver)

    def props(self):
        return {"UUID": SERVICE_UUID, "Primary": True}


class WallpaperCharacteristic(dbus.service.Object):
    def __init__(self, bus, path, service_path, receiver):
        self.path, self.service_path, self.receiver = path, service_path, receiver
        self.notifying = False
        super().__init__(bus, path)

    def props(self):
        return {"UUID": CHAR_UUID, "Service": dbus.ObjectPath(self.service_path),
                "Flags": dbus.Array(["write", "encrypt-write", "notify", "encrypt-notify"], signature="s")}

    @dbus.service.method(PROPS, in_signature="ss", out_signature="v")
    def Get(self, interface, prop):
        return self.props()[prop]

    @dbus.service.method(PROPS, in_signature="s", out_signature="a{sv}")
    def GetAll(self, interface):
        return self.props()

    @dbus.service.method("org.bluez.GattCharacteristic1", in_signature="aya{sv}")
    def WriteValue(self, value, options):
        if int(options.get("offset", 0)) != 0:
            raise dbus.exceptions.DBusException("org.bluez.Error.InvalidOffset")
        self.report(self.receiver.feed(bytes(value)))

    @dbus.service.method("org.bluez.GattCharacteristic1")
    def StartNotify(self):
        self.notifying = True

    @dbus.service.method("org.bluez.GattCharacteristic1")
    def StopNotify(self):
        self.notifying = False

    @dbus.service.signal(PROPS, signature="sa{sv}as")
    def PropertiesChanged(self, interface, changed, invalidated):
        pass

    def report(self, status):
        """Tell the phone how it is going (progress / saved / failed)."""
        if not status:
            return
        print(status, flush=True)
        if not self.notifying:
            return
        short = {k: status[k] for k in ("id", "state", "received", "total", "reason") if status.get(k) is not None}
        value = dbus.Array(json.dumps(short, separators=(",", ":")).encode(), signature="y")
        self.PropertiesChanged("org.bluez.GattCharacteristic1", {"Value": value}, [])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--folder", default=os.path.expanduser("~/Pictures/Visteon"))
    args = parser.parse_args()

    dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)
    bus = dbus.SystemBus()
    receiver = Receiver(args.folder)
    service = Service(bus, receiver)
    app = Application(bus, service)
    manager = dbus.Interface(bus.get_object(BLUEZ, "/org/bluez/hci0"), GATT_MANAGER)
    loop = GLib.MainLoop()
    manager.RegisterApplication(app, {},
        reply_handler=lambda: print("[Wallpaper] GATT service ready:", SERVICE_UUID, flush=True),
        error_handler=lambda e: (print("[Wallpaper] Registration failed:", e, flush=True), loop.quit()))
    GLib.timeout_add_seconds(1, lambda: (service.char.report(receiver.check_timeout()), True)[1])
    loop.run()


if __name__ == "__main__":
    main()
