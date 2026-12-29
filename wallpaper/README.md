# Wallpaper from the phone app (Pi side)

The phone app sends a JPEG over BLE (contract: `../PHONE_APP_WALLPAPER.md`). This small
receiver adds one GATT service next to the Visteon backend's own service, saves the
picture in `~/Pictures/Visteon` and writes progress to `~/Pictures/Visteon/.transfer.json`.
The cockpit UI lists the folder in Settings > Background and shows the progress.

It is separate from `backend-gateway` on purpose, so the backend is not touched.

## Install on the Pi
1. `sudo apt install python3-dbus python3-gi`
2. The user running it must be allowed to use BlueZ (usually the `bluetooth` group):
   `sudo usermod -aG bluetooth $USER`, then log out and in.
3. Copy this folder to `~/visteon-cockpit/pi-wallpaper/` (or change `ExecStart` in the service file).
4. Try it by hand: `python3 ~/visteon-cockpit/pi-wallpaper/wallpaper_receiver.py`
   It prints `[Wallpaper] GATT service ready: 7f510020-...`.
5. Run at login:
   ```
   mkdir -p ~/.config/systemd/user
   cp visteon-wallpaper.service ~/.config/systemd/user/
   systemctl --user daemon-reload && systemctl --user enable --now visteon-wallpaper
   ```

## Files
- `wallpaper_protocol.py`: packet format, checks (size, CRC-32, JPEG), saving, status file. Also used by `tools/send_wallpaper.py`.
- `wallpaper_receiver.py`: BlueZ GATT service (D-Bus), passes writes to the protocol code, sends progress back as notifications.
- `visteon-wallpaper.service`: systemd user service.

## Not tested yet
This was tested with `tools/send_wallpaper.py` (same protocol code, no Bluetooth). The BlueZ
part has not run on a real Pi with a phone yet. Things to check on the Pi:
- the service shows up in nRF Connect next to `7f510000-...` after pairing;
- writes are accepted only on a paired link (`encrypt-write`);
- if BlueZ rejects a second GATT application, the backend team adds the characteristic
  `7f510006-...` to their own service instead, following the same rules as `wallpaper_protocol.py`.
