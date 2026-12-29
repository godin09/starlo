# Starlo | Automotive digital cockpit

Starlo is a Raspberry Pi 4 cockpit prototype developed for the Visteon Scholar Project. It brings vehicle telemetry, turn-by-turn directions, music, calling and a voice assistant to a 7-inch touchscreen.

**[Android app](android) · [Dashboard](ui) · [Gateway](gateway) · [Voice assistant](assistant) · [Sensor firmware](firmware) · [Desktop preview](tools/preview)**

## How the system works

The ESP32 sends sensor readings over Bluetooth Low Energy. The Android app provides location and route guidance over Bluetooth Classic or BLE. The R6 gateway publishes the combined state to the Qt dashboard over a local WebSocket. Starlo handles supported voice requests locally and can relay explicit online questions through the phone.

This repository contains development sources for a bench prototype. The ESP32 sketch is a GPIO4 and ADC candidate. Verify the deployed firmware, sensor wiring and voltage levels before flashing. Runtime AI models, private settings and offline map tiles require separate provisioning.

## Start on a laptop

On Windows with Python installed, double-click `tools/preview/run-preview.cmd`. First use installs PySide6 Essentials in an isolated environment. With PySide6 already installed, use `python tools/preview/preview.py` or add `--intro` for the silent V22 startup. The preview uses simulated services and skips live maps, calls, phone pairing and hardware. Edit `ui/qml/main.qml`, `ui/qml/components/IntroSplash.qml` and `ui/qml/infotainment/`. Internal Nova names remain for compatibility.

Open `android/` as a project in Android Studio. Use JDK 17, Android SDK 37 and the included Gradle wrapper. From that directory on Windows run

    .\gradlew.bat :app:assembleDebug :domain:test testDebugUnitTest

On Linux use `bash gradlew` with the same tasks. The debug app label is Visteon Sync. This is SearchLink 0.9.14-starlo-search, version code 29. Test with a separate device if signatures differ from the installed APK. Keep signing credentials and API keys outside source control. See `android/MAP_CONFIGURATION.md` and check the current Gradle configuration before adding local overrides.

## Where to work

| Area | Entry points |
|---|---|
| Phone connection and navigation | android/bluetooth, android/navigation and android/data. Start with AndroidClusterRepository.kt, ClassicSync.kt, GattClient.kt and CockpitSync.kt |
| Pi gateway R6 | gateway/src/main.cpp, classic_sync.h, cockpit_sync.h, ble_gateway.cpp, bluetooth_manager.h and telephony_manager.cpp |
| Dashboard | ui/src/cluster_controller.cpp, websocket_client.cpp, panel_bridge.h and ui_settings.h |
| Starlo | speech/voice-contact.cpp, live.h and nav.h. Conversation 30 worker in assistant/assistant.cpp. Phone relay in assistant/relay.cpp and NovaRelay.kt |
| Wake | wake/ contains factory Starlo weights, feature models, a synthetic test sample and calibration utilities. No owner calibration |
| Vehicle | firmware/VisLive/VisLive.ino is the D4 DHT22 candidate for ESP32 Dev Module using Arduino ESP32 BLE and DHT libraries. Verify board and wiring before flashing. The deployed firmware version is unconfirmed |
| Maps and pictures | maps/ contains the places index and attribution. wallpaper/ is the separate optional picture receiver. Verify support in the phone build before enabling |
| Operations | tools/ contains optional PowerShell scripts for an existing compatible installation. Review the SSH address and scripts before use. Boot and audio changes are outside the laptop preview |

The gateway and UI communicate via WebSocket on port 8765. Phone data uses Bluetooth Classic and BLE. Check both paths when changing the protocol. Keep one selected phone for app, navigation, music and calls. Preserve zero sensor readings separately from unavailable data. Keep call confirmation and cancellation checks. Test route start and end from both devices, reconnects, AUX and Bluetooth playback, wake and single tap on a parked bench.

## Linux development

Use Bash, C++17, CMake, Ninja, pkg-config, Python 3 and Qt 6 development packages for Core, Gui, Network, DBus, SerialPort and WebSockets. From this directory run

    bash build-linux.sh --replay-only

This builds the gateway, runs its tests, builds the speech client and runs synthetic assistant tests. For the full build, also install Qt Quick/QML development packages and OpenSSL development files. Use `bash build-linux.sh`. Set LLAMA_SRC to a llama.cpp b6000 source tree and LLAMA_BUILD to its compiled library tree to additionally build the model-backed worker. The replay worker has no model. Output goes under out/. No services are installed by this build.

## Required for an independent Pi

The day and night styles in maps/ came from the deployed V22 dashboard. The build copies them to the output directory. Their default file URLs point to the original Pi map directory. To use your own copy, set STARLO_MAP_ROOT to the directory containing tiles/ and labels-v1/fonts/ before running the full build. The actual tiles and glyph files are separate.

The team edition keeps a guard for desktop previews without VISTEON_PANEL, a portable microphone launcher, a configurable startup speaker, factory wake weights and a synthetic test phone address. Export VISTEON_PIPER_MODEL and put the Piper executable on PATH. Keep any device-specific legacy wake launcher in the installed environment.

Keep an owner-only image of the working SD card. A fresh Pi needs provisioning. Obtain matching Qt Location, Positioning, EGLFS and MapLibre plugins, map style.json and night.json beside the ui build directory, offline tiles and tile service, and the appropriate display and service settings. Recreate the user services, Bluetooth and D-Bus permissions, BlueZ, oFono, PipeWire, WirePlumber, contacts and artwork helpers. Configure VISTEON_PANEL, VISTEON_SOCKET, VISTEON_MIC_SCRIPT, VISTEON_NATIVE_MAP and the audio environment. The shared mic launcher expects the local voice binary and Piper environment. Startup sound defaults to silent. Configure STARLO_INTRO_SINK with a local bluez_output sink and supply your own authorized intro.wav if needed.

Speech needs Whisper Tiny and Base servers, Piper voice files and the resident speech service. Supply a compatible Qwen GGUF, llama.cpp shared libraries, Python NumPy and ONNX Runtime. Recreate private relay credentials and phone binding locally. Never share link.key, nav.id, Gemini keys, phonebooks, signing keys or the SD image. Current online queries use the explicit Ask online command. Confirm Gemini separately on a connected phone.

The original production service files, online credentials, runtime models above, private caches, map tiles and deployment history are excluded. Do not overwrite a running Pi with this folder. Review third-party licenses before redistribution. See docs/PROFILES.md for a future proposal. Verify file integrity with `sha256sum -c SHA256SUMS` from the repository root on Linux.
