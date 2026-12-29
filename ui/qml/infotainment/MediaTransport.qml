import QtQuick

// Music transport used on Home and on the Media page (user's reference bar):
//   shuffle · previous · large round play/pause · next · repeat
//   elapsed time ─────────────●──────── track length
//
// Data:     bluetoothStatus.media from the Pi backend
//           (available, busy, address, playback, position_ms, duration_ms).
// Commands: ClusterController.controlMedia(Play|Pause|Next|Previous, address)
//           -> {"action":"MEDIA_CONTROL","method":...,"address":...}
//           ClusterController.seekMedia(position_ms, address)
//           -> {"action":"SEEK_MEDIA","position_ms":...,"address":...}
// The Pi backend (December 5 baseline) has no shuffle, repeat or seek command,
// so shuffle/repeat stay dimmed. The progress line can be dragged only where
// `seekable` is set (Media page); Home keeps it display-only. Without backend
// seek support the position springs back to the phone's on the next snapshot.
Column {
    id: transport
    required property var controller
    property var media: ({})
    property bool compact: false          // Home card uses the smaller size
    property bool seekable: false         // drag the progress line (Media page only)
    signal commandSent(string method)     // Media page flips the cover on Next/Previous

    readonly property bool ready: controller.backendConnected && !!media.available
    readonly property bool enabledControls: ready && !media.busy
    // Real backend sends BlueZ "playback" ("playing"/"paused"/...); older mock sends "playing".
    readonly property bool playing: ready &&
        (media.playing === true || String(media.playback || "").toLowerCase() === "playing")
    readonly property bool durationKnown: ready && typeof media.duration_ms === "number" && isFinite(media.duration_ms) && media.duration_ms > 0
    readonly property bool positionKnown: ready && typeof media.position_ms === "number" && isFinite(media.position_ms) && media.position_ms >= 0

    // The backend polls BlueZ once a second, but many phones only update the
    // AVRCP position on play/pause/track change. Between snapshots the shown
    // time advances locally while the phone says it is playing, and snaps
    // back to the phone's value on every new snapshot.
    property real baseMs: positionKnown ? media.position_ms : 0
    property real elapsedSinceBase: 0
    onBaseMsChanged: { elapsedSinceBase = 0; if (!seekArea.pressed) scrub = -1 }
    onPlayingChanged: elapsedSinceBase = 0
    readonly property real trackLength: durationKnown ? media.duration_ms : 0
    onTrackLengthChanged: elapsedSinceBase = 0
    readonly property real shownMs: !positionKnown ? 0
        : Math.min(baseMs + (playing ? elapsedSinceBase : 0), durationKnown ? media.duration_ms : Number.MAX_VALUE)
    // While dragging, and until the next snapshot, the line shows where it was let go.
    property real scrub: -1
    readonly property real progress: scrub >= 0 ? scrub
        : durationKnown && positionKnown ? Math.max(0, Math.min(1, shownMs / media.duration_ms)) : 0
    Timer { id: scrubHold; interval: 2500; onTriggered: transport.scrub = -1 }
    Timer {
        interval: 250; repeat: true
        running: transport.playing && transport.positionKnown && transport.visible
        onTriggered: transport.elapsedSinceBase += interval
    }

    function formatTime(ms) {
        const total = Math.floor(ms / 1000)
        const h = Math.floor(total / 3600)
        const m = Math.floor(total / 60) % 60
        const sec = total % 60
        return (h > 0 ? h + ":" + (m < 10 ? "0" : "") : "") + m + ":" + (sec < 10 ? "0" : "") + sec
    }
    function send(method) {
        if (method === "") return
        controller.controlMedia(method, String(media.address || ""))
        commandSent(method)
    }

    readonly property int playSize: compact ? 44 : 68
    readonly property int sideSize: compact ? 38 : 54
    spacing: compact ? 6 : 16

    Row {
        anchors.horizontalCenter: parent.horizontalCenter
        spacing: transport.compact ? 10 : 30
        Repeater {
            model: [
                { kind: "shuffle",   method: "",         supported: false },
                { kind: "previous",  method: "Previous", supported: true },
                { kind: "playpause", method: "",         supported: true },
                { kind: "next",      method: "Next",     supported: true },
                { kind: "repeat",    method: "",         supported: false }
            ]
            delegate: Item {
                id: btn
                required property var modelData
                readonly property bool isPlay: modelData.kind === "playpause"
                readonly property bool active: modelData.supported && transport.enabledControls
                width: isPlay ? transport.playSize : transport.sideSize
                height: transport.playSize
                opacity: active ? 1 : (modelData.supported ? 0.45 : 0.28)

                // Large round play/pause (cream disc, dark glyph) as in the reference.
                Rectangle {
                    visible: btn.isPlay
                    anchors.centerIn: parent
                    width: transport.playSize; height: width; radius: width / 2
                    color: Theme.textPrimary
                    scale: tap.pressed ? 0.9 : 1
                    Behavior on scale { NumberAnimation { duration: 90 } }
                    CockpitIcon {
                        anchors.centerIn: parent
                        anchors.horizontalCenterOffset: transport.playing ? 0 : parent.width * 0.04
                        width: parent.width * 0.44; height: width; glow: 0
                        kind: transport.playing ? "pause" : "play"
                        ink: Theme.textOnAccent
                    }
                }
                // Side buttons: glyphs with a soft round press highlight.
                Rectangle {
                    visible: !btn.isPlay
                    anchors.centerIn: parent
                    width: transport.sideSize; height: width; radius: width / 2
                    color: tap.pressed ? Theme.buttonPressed : "transparent"
                    CockpitIcon {
                        anchors.centerIn: parent
                        width: transport.compact ? 20 : 28; height: width
                        kind: btn.modelData.kind
                        ink: Theme.icon
                    }
                }
                MouseArea {
                    id: tap
                    anchors.fill: parent
                    anchors.margins: transport.compact ? -3 : -6   // easier to hit while driving
                    enabled: btn.active
                    onClicked: transport.send(btn.isPlay ? (transport.playing ? "Pause" : "Play") : btn.modelData.method)
                }
            }
        }
    }

    // Elapsed · progress · length on one line, as in the reference.
    Item {
        width: parent.width
        height: transport.compact ? 14 : 22
        Text {
            id: elapsedText
            anchors.left: parent.left; anchors.verticalCenter: parent.verticalCenter
            width: transport.compact ? 32 : 46
            text: transport.scrub >= 0 ? transport.formatTime(transport.scrub * transport.trackLength)
                : transport.positionKnown ? transport.formatTime(transport.shownMs) : ""
            color: Theme.textSecondary; font.pixelSize: transport.compact ? 11 : 14
            font.family: Theme.fontNumeric
        }
        Text {
            id: lengthText
            anchors.right: parent.right; anchors.verticalCenter: parent.verticalCenter
            width: transport.compact ? 32 : 46; horizontalAlignment: Text.AlignRight
            text: transport.durationKnown ? transport.formatTime(transport.media.duration_ms) : ""
            color: Theme.textSecondary; font.pixelSize: transport.compact ? 11 : 14
            font.family: Theme.fontNumeric
        }
        Rectangle {
            id: bar
            anchors.left: elapsedText.right; anchors.leftMargin: 6
            anchors.right: lengthText.left; anchors.rightMargin: 6
            anchors.verticalCenter: parent.verticalCenter
            height: transport.compact ? 4 : 5; radius: height / 2
            color: Theme.track
            Rectangle {
                height: parent.height; radius: parent.radius
                width: parent.width * transport.progress
                color: Theme.textPrimary
            }
            // Position dot; grows while it is being dragged.
            Rectangle {
                visible: !transport.compact && transport.durationKnown && transport.positionKnown
                width: seekArea.pressed ? 18 : 12; height: width; radius: width / 2
                anchors.verticalCenter: parent.verticalCenter
                x: parent.width * transport.progress - width / 2
                color: Theme.textPrimary
            }
            MouseArea {
                id: seekArea
                anchors.verticalCenter: parent.verticalCenter
                width: parent.width; height: 36          // finger-sized
                enabled: transport.seekable && transport.enabledControls && transport.durationKnown
                preventStealing: true                    // keep page swipe out of it
                function fraction(px) { return Math.max(0, Math.min(1, px / width)) }
                onPressed: mouse => { scrubHold.stop(); transport.scrub = fraction(mouse.x) }
                onPositionChanged: mouse => transport.scrub = fraction(mouse.x)
                onReleased: mouse => {
                    transport.scrub = fraction(mouse.x)
                    transport.controller.seekMedia(Math.round(transport.scrub * transport.trackLength),
                                                   String(transport.media.address || ""))
                    scrubHold.restart()
                }
                onCanceled: transport.scrub = -1
            }
        }
    }
}
