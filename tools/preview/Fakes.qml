import QtQuick

// Pretend services for the desktop preview (preview.py hands each property
// below to ../../cluster-ui/qml/main.qml, the same names the real app uses).
// Nothing here is built into the real app. Start with run-preview.cmd.
QtObject {
    id: preview
    property bool skipIntro: true
    property bool nativeMapEnabled: false
    property bool navigationTestEnabled: false

    // ---- Pretend music phone + speaker -------------------------------------
    property var tracks: [   // same songs as tools/fake_backend.py
        { title: "Afterglow", artist: "Mira Lane" },
        { title: "Blue Hour", artist: "Kavi Rao" },
        { title: "Golden Mile", artist: "Aster Vale" },
        { title: "Violet Static", artist: "Juno Park" },
        { title: "Sea Glass", artist: "Mira Lane" },
        { title: "Ember Road", artist: "Juno Park" },
        { title: "Night Drive", artist: "Kavi Rao" }
    ]
    property real cabinTemp: 26.5
    property int track: 0
    property bool playing: true
    property int positionMs: 0
    property int volume: 40
    property bool muted: false
    property bool backendUp: true
    property var covers: previewCovers   // tools/sample-covers, passed in by preview.py
    property Timer clock: Timer {
        interval: 1000; running: preview.playing; repeat: true
        onTriggered: {
            preview.positionMs += 1000
            if (preview.positionMs >= 200000) { preview.positionMs = 0; preview.track = (preview.track + 1) % preview.tracks.length }
        }
    }
    property QtObject clusterController: QtObject {
        property bool backendConnected: preview.backendUp
        property bool bleConnected: preview.backendUp
        property bool sensorValid: preview.backendUp
        property real fuel: 68; property real battery: 12.6; property real batteryPercent: 82
        property bool lowFuel: false; property bool batteryFault: false
        property real cabinTemp: 26.5
        property real temperature: 36; property bool temperatureHigh: temperature >= 60
        property bool navigationReady: false; property bool positionValid: false
        property real latitude: 0; property real longitude: 0; property real heading: 0; property real speed: 0
        property string navStatus: ""; property string navStreet: ""; property string navManeuver: ""
        property string navDistance: "85 m"; property real mapKmh: 12; property var driveInfo: ({}); property string navEta: ""; property string navRemaining: ""
        property var destination: ({}); property bool routeReady: false; property var routePoints: []
        property string routeId: ""; property string geometryRouteId: ""
        property var voice: ({ busy: false, status: "" })
        property var telephony: ({ available: true, mic_available: true, has_active_call: false, dial_pending: false })
        property var bluetoothStatus: ({
            music_connection: "Connected",
            devices: [{ name: "Preview phone", address: "AA:BB", music_selected: true }],
            volume: { available: true, busy: false, percent: preview.volume, muted: preview.muted },
            media: {
                available: true, busy: false, address: "AA:BB",
                title: preview.tracks[preview.track].title, artist: preview.tracks[preview.track].artist,
                album: "Desktop preview", playback: preview.playing ? "playing" : "paused",
                position_ms: preview.positionMs, duration_ms: 200000,
                artwork_url: preview.covers[preview.track] || ""
            }
        })
        signal backendConnectionChanged()
        onBackendConnectedChanged: backendConnectionChanged()
        function controlMedia(method, address) {
            console.log("UI sent MEDIA_CONTROL", method)
            if (method === "Play") preview.playing = true
            else if (method === "Pause") preview.playing = false
            else if (method === "Next" || method === "Previous") {
                preview.track = (preview.track + (method === "Next" ? 1 : preview.tracks.length - 1)) % preview.tracks.length
                preview.positionMs = 0
            }
        }
        function seekMedia(positionMs, address) {
            console.log("UI sent SEEK_MEDIA", positionMs)
            preview.positionMs = positionMs
        }
        function setSpeakerVolume(p) { console.log("UI sent SET_SPEAKER_VOLUME", p); preview.volume = p }
        function setSpeakerMute(m) { preview.muted = m }
        function setVoiceMuted(m) {} function setCallAudioMode(m) {} function requestCallAction(p, m) {}
        function dialNumber(n, t) {} function endGuidance() {} function destinationRequest(q, s, i) {} function selectAudioOutput(m) {}
        function beginPhonePairing() {} function beginSpeakerScan() {} function closePhonePairing() {}
        function confirmPhonePairing(t, a) {} function forgetDevice(a) {} function pairPhone(a) {}
        function pairSpeaker(a) {} function selectAudioDevice(a, o) {} function selectNavigationPhone(a) {}
    }

    // ---- Pretend AI Mic: listening -> thinking -> answer card ---------------
    property QtObject offlinePanel: QtObject {
        id: mic
        property bool listening: false
        property string status: ""
        property bool nova: false
        property bool armed: false
        signal localIntent(var action)
        signal activated()
        signal directPlayback(string method)
        signal received(var card)
        signal failure(string text)
        function gate(allow, busy) {}
        function toggleNova() {}
        function announceVolume(level, raised) {}
        function findPerson(target, name) { return { error: "No contacts in the preview." } }
        function listen(target) {
            listening = true; status = "Listening…"; micSteps.step = 0; micSteps.restart()
        }
    }
    property Timer micTimer: Timer {
        id: micSteps
        property int step: 0
        interval: 1800; repeat: true
        onTriggered: {
            if (step === 0) { mic.status = "Thinking…"; step = 1; return }
            stop(); mic.listening = false; mic.status = ""
            const m = preview.clusterController.bluetoothStatus.media
            mic.received({ question: "What song is playing?", text: m.title + " by " + m.artist + ".", action: {} })
        }
    }

    property QtObject systemPower: QtObject {
        property bool pending: false
        property string status: "Preview: power controls do nothing."
        function shutdown() {} function reboot() {}
    }
    property QtObject startupAudio: QtObject { property bool running: false; function start() { running=true } }
    property QtObject contactBook: QtObject {
        property var entries: []; property string status: "No contacts in the preview."
        function load(target) {}
    }
    property QtObject uiSettings: QtObject {
        property string picturesFolder: "(desktop preview: own pictures not listed)"
        property var store: ({})
        function value(k, d) { return store[k] !== undefined ? store[k] : d }
        function setValue(k, v) { store[k] = v }
        property var transfer: ({})
        signal picturesChanged()
        function pictures() { return [] }
        function deletePicture(url) { return false }
    }

}
