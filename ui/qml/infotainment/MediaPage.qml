import QtQuick

// Media page: immersive player (teammate's media design, merged onto our
// Plum Glow / Night Indigo theme and the existing MediaTransport/VolumeControl).
//   Now playing - 3D tilted album cover with floor reflection and a silk
//                 ribbon that drifts while music plays.
//                 Swipe the cover left/right for Next/Previous (it flips).
//   Albums      - cover-flow shelf. Tap the cover or "Albums" to open it.
// All data comes from bluetoothStatus (Pi backend); commands go through
// ClusterController.controlMedia (MEDIA_CONTROL) as before.
//
// Shelf source: `library` (optional list of {title, artist, artwork_url}) when
// something supplies a real library, otherwise the tracks played this session.
// The Pi backend only reports the current track, so the shelf fills as songs
// change. Picking a shelf entry (selectTrack) only works with a real library.
Rectangle {
    id: page
    required property var controller
    property var library: []
    property int current: 0
    signal selectTrack(int entry)
    property bool browsing: false

    property var bt: controller.bluetoothStatus || ({})
    property var audio: bt.volume || ({})
    property var media: bt.media || ({})
    property bool mediaReady: controller.backendConnected && !!media.available
    property bool volumeAvailable: controller.backendConnected && !!audio.available
    readonly property bool playing: mediaReady &&
        (media.playing === true || String(media.playback || "").toLowerCase() === "playing")
    readonly property bool canPlay: mediaReady && !media.busy && !!media.address
    property string phoneName: {
        const devices = bt.devices || []
        for (let i = 0; i < devices.length; ++i)
            if (devices[i].music_selected) return devices[i].name
        return "No music phone selected"
    }
    readonly property string statusText: !controller.backendConnected ? "Backend offline"
        : !mediaReady ? (bt.music_connection || "Select a music phone in System")
        : media.busy ? "Sending playback command…"
        : (media.command_status || (media.title ? "" : "Start music on your phone"))
    readonly property string volumeNote: !controller.backendConnected ? ""
        : !volumeAvailable ? "Speaker volume unavailable"
        : String(audio.status || "").indexOf("Audio control failed") === 0 ? audio.status : ""

    // ---- Shelf: real library if given, else this session's tracks --------
    property var history: []
    property int historyIndex: 0
    readonly property bool externalShelf: library.length > 0
    readonly property var shelf: externalShelf ? library : history
    readonly property int shelfIndex: externalShelf ? current : historyIndex
    onMediaChanged: rememberTrack()
    onShelfChanged: if (shelf.length < 2) browsing = false
    function rememberTrack() {
        // Read media directly: other bindings may not have caught up yet.
        const m = controller.bluetoothStatus && controller.bluetoothStatus.media
        if (!m || !m.available || !m.title) return
        const trackKey = m.title + "\n" + (m.artist || "")
        const list = history.slice()
        const art = m.artwork_url || ""
        let i = list.findIndex(e => e.key === trackKey)
        if (i < 0) {
            list.push({ key: trackKey, title: m.title, artist: m.artist || "", artwork_url: art })
            if (list.length > 12) list.shift()
            i = list.length - 1
        } else if (art !== "" && list[i].artwork_url !== art) {
            list[i] = Object.assign({}, list[i], { artwork_url: art })
        } else if (i === historyIndex) {
            return
        }
        history = list
        historyIndex = i
    }

    function send(method) {
        if (!canPlay) return
        controller.controlMedia(method, String(media.address))
        flip(method)
    }
    function flip(method) {
        if (method !== "Next" && method !== "Previous") return
        flipAnim.dir = method === "Next" ? 1 : -1
        flipAnim.restart()
    }

    color: Theme.panel; radius: Theme.radius; border.width: 1; border.color: Theme.panelBorder
    clip: true

    // ---- Background: drifting silk ribbon --------------------------------
    // No cover tint here: cover colours behind the page come only from the
    // "Album cover" background (Backdrop.qml), so other backgrounds stay fixed.
    Item {
        id: ribbon
        width: parent.width * 1.13; height: parent.height * 0.6
        y: parent.height * 0.4
        opacity: !page.mediaReady ? 0.25 : page.browsing ? 0.3 : (Theme.dark ? 0.75 : 0.6)
        Behavior on opacity { NumberAnimation { duration: 280; easing.type: Easing.OutCubic } }
        SequentialAnimation on x {
            running: page.visible && page.playing
            loops: Animation.Infinite
            NumberAnimation { to: -page.width * 0.125; duration: 7200; easing.type: Easing.InOutSine }
            NumberAnimation { to: 0; duration: 7200; easing.type: Easing.InOutSine }
        }
        Image { anchors.fill: parent; source: "silk.png"; fillMode: Image.Stretch }
        Rectangle {   // melt the ribbon into the panel
            anchors.fill: parent
            gradient: Gradient {
                GradientStop { position: 0.0; color: "transparent" }
                GradientStop { position: 0.5; color: "transparent" }
                GradientStop { position: 1.0; color: Qt.rgba(Theme.panelSolid.r, Theme.panelSolid.g, Theme.panelSolid.b, 0.65) }
            }
        }
    }

    // ---- Albums / Now playing toggle ---------------------------------------
    Rectangle {
        anchors.right: parent.right; anchors.rightMargin: 24
        y: 16; width: 132; height: 42; radius: 21; z: 5
        visible: page.shelf.length > 1
        color: toggleTouch.pressed ? Theme.buttonPressed : Theme.buttonFill
        border.width: 1; border.color: Theme.overlayBorder
        Text {
            anchors.centerIn: parent
            text: page.browsing ? "Now playing" : "Albums"
            color: Theme.textPrimary; font.pixelSize: 15; font.weight: Font.DemiBold
        }
        MouseArea { id: toggleTouch; anchors.fill: parent; anchors.margins: -4; onClicked: page.browsing = !page.browsing }
    }

    // ---- Now playing --------------------------------------------------------
    Item {
        anchors.fill: parent
        visible: !page.browsing

        Rectangle {
            id: cover
            x: 48; anchors.verticalCenter: parent.verticalCenter; anchors.verticalCenterOffset: -20
            width: Math.min(290, parent.height - 120); height: width; radius: 16
            color: Theme.card; border.width: 1; border.color: Theme.overlayBorder

            // Resting 15° tilt, follows the finger while dragging.
            property real dragOffset: 0
            property real flipAngle: 15
            transform: [
                Translate {
                    x: cover.dragOffset * 0.45
                    Behavior on x { NumberAnimation { duration: 220; easing.type: Easing.OutCubic } }
                },
                Rotation {
                    axis { x: 0; y: 1; z: 0 }
                    origin.x: cover.width / 2; origin.y: cover.height / 2
                    angle: Math.max(-55, Math.min(55, cover.flipAngle - cover.dragOffset * 0.22))
                    Behavior on angle { NumberAnimation { duration: 260; easing.type: Easing.OutCubic } }
                }
            ]

            Rectangle {   // floor reflection
                anchors.top: parent.bottom; anchors.topMargin: 6
                width: parent.width; height: parent.height * 0.22; radius: 8
                opacity: 0.22
                gradient: Gradient {
                    GradientStop { position: 0; color: Theme.icon }
                    GradientStop { position: 1; color: "transparent" }
                }
            }
            Image {
                id: albumCover
                anchors.fill: parent; anchors.margins: 1
                source: page.mediaReady ? (page.media.artwork_url || "") : ""
                asynchronous: true; fillMode: Image.PreserveAspectCrop
            }
            CockpitIcon {
                visible: albumCover.status !== Image.Ready
                kind: "music"; ink: page.mediaReady ? Theme.icon : Theme.textMuted; glow: 0
                width: parent.width * 0.32; height: width; anchors.centerIn: parent
            }

            SequentialAnimation {
                id: flipAnim
                property int dir: 1   // 1 = Next, -1 = Previous
                NumberAnimation { target: cover; property: "flipAngle"; to: 15 - 48 * flipAnim.dir; duration: 140; easing.type: Easing.InQuad }
                NumberAnimation { target: cover; property: "flipAngle"; to: 15; duration: 260; easing.type: Easing.OutBack }
            }

            MouseArea {
                anchors.fill: parent
                preventStealing: true   // cover swipe = skip track, not page swipe
                property real startX: 0
                onPressed: mouse => { startX = mouse.x; cover.dragOffset = 0 }
                onPositionChanged: mouse => { if (pressed) cover.dragOffset = mouse.x - startX }
                onReleased: mouse => {
                    const dx = mouse.x - startX
                    cover.dragOffset = 0
                    if (Math.abs(dx) > 50) page.send(dx < 0 ? "Next" : "Previous")
                    else if (Math.abs(dx) < 12 && page.shelf.length > 1) page.browsing = true
                }
                onCanceled: cover.dragOffset = 0
            }
        }

        Column {
            id: info
            anchors.left: cover.right; anchors.leftMargin: 56
            anchors.right: parent.right; anchors.rightMargin: 40
            anchors.verticalCenter: parent.verticalCenter
            spacing: 6

            Text {
                text: "BLUETOOTH AUDIO" + (page.mediaReady && page.media.playback ? " · " + String(page.media.playback).toUpperCase() : "")
                color: Theme.label; font.pixelSize: 12; font.letterSpacing: Theme.captionSpacing
            }
            Text {
                width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText
                text: page.mediaReady && page.media.title ? page.media.title : "No track information"
                color: Theme.textPrimary; font.pixelSize: 30; font.weight: Font.DemiBold
            }
            Text {
                width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText
                text: page.mediaReady && page.media.artist ? page.media.artist : "Artist unavailable"
                color: Theme.textSecondary; font.pixelSize: 18
            }
            Text {
                width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText
                text: page.phoneName + (page.mediaReady && page.media.album ? " · " + page.media.album : "")
                color: Theme.label; font.pixelSize: 13
            }

            Item { width: 1; height: 18 }

            MediaTransport {
                width: parent.width
                seekable: false // Installed backend has no absolute seek.
                controller: page.controller
                media: page.media
                onCommandSent: method => page.flip(method)
            }

            Item { width: 1; height: 22 }

            Text { text: "SPEAKER VOLUME"; color: Theme.label; font.pixelSize: 12; font.letterSpacing: Theme.captionSpacing }
            VolumeControl {
                width: parent.width
                controller: page.controller
                audio: page.audio
            }

            Item { width: 1; height: 8 }

            Text {
                width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText
                visible: text !== ""
                text: page.statusText + (page.volumeNote === "" ? "" : (page.statusText !== "" ? " · " : "") + page.volumeNote)
                color: Theme.textMuted; font.pixelSize: 13
            }
        }
    }

    // ---- Albums: cover-flow shelf -------------------------------------------
    Item {
        anchors.fill: parent
        visible: page.browsing

        Text {
            x: 32; y: 28
            text: "ALBUMS"
            color: Theme.label; font.pixelSize: 12; font.letterSpacing: Theme.captionSpacing
        }

        Repeater {
            model: page.browsing ? page.shelf : []
            delegate: Item {
                id: card
                required property int index
                required property var modelData
                // Distance from the centre cover (wraps round with a real library).
                readonly property int len: Math.max(1, page.shelf.length)
                readonly property real delta: page.externalShelf
                    ? (index - page.shelfIndex + len + Math.floor(len / 2)) % len - Math.floor(len / 2)
                    : index - page.shelfIndex
                readonly property real absDelta: Math.abs(delta)
                readonly property bool isCenter: delta === 0

                width: Math.round(page.height * 0.42); height: width
                y: 56
                x: (page.width - width) / 2 + delta * page.width * 0.142
                z: 10 - absDelta
                scale: Math.max(0.62, 1.0 - 0.13 * absDelta)
                opacity: Math.max(0.32, 1.0 - 0.18 * absDelta)
                visible: absDelta <= 3
                Behavior on x { NumberAnimation { duration: 280; easing.type: Easing.OutCubic } }
                Behavior on scale { NumberAnimation { duration: 280; easing.type: Easing.OutCubic } }
                Behavior on opacity { NumberAnimation { duration: 240; easing.type: Easing.OutCubic } }

                transform: Rotation {
                    axis { x: 0; y: 1; z: 0 }
                    origin.x: card.width / 2; origin.y: card.height / 2
                    angle: card.isCenter ? 0 : (card.delta < 0 ? 42 : -42)
                    Behavior on angle { NumberAnimation { duration: 280; easing.type: Easing.OutCubic } }
                }

                Rectangle {   // floor reflection
                    anchors.top: parent.bottom; anchors.topMargin: 4
                    width: parent.width; height: parent.height * 0.24; radius: 8
                    opacity: card.isCenter ? 0.22 : 0.10
                    gradient: Gradient {
                        GradientStop { position: 0; color: Theme.icon }
                        GradientStop { position: 1; color: "transparent" }
                    }
                }
                Rectangle {
                    anchors.fill: parent; radius: 12
                    color: Theme.card
                    border.color: card.isCenter ? Theme.accentGold : Theme.overlayBorder
                    border.width: card.isCenter ? 2 : 1
                    clip: true
                    Image {
                        id: shelfArt
                        anchors.fill: parent; anchors.margins: card.isCenter ? 2 : 1
                        source: card.modelData && card.modelData.artwork_url ? card.modelData.artwork_url : ""
                        fillMode: Image.PreserveAspectCrop; asynchronous: true
                    }
                    CockpitIcon {
                        visible: shelfArt.status !== Image.Ready
                        kind: "music"; ink: Theme.icon; glow: 0
                        width: parent.width * 0.3; height: width; anchors.centerIn: parent
                    }
                }

                MouseArea {
                    anchors.fill: parent
                    preventStealing: true
                    property real startX: 0
                    onPressed: mouse => startX = mapToItem(page, mouse.x, mouse.y).x
                    onReleased: mouse => {
                        const dx = mapToItem(page, mouse.x, mouse.y).x - startX
                        if (Math.abs(dx) > 38) page.send(dx < 0 ? "Next" : "Previous")
                        else if (card.isCenter) page.browsing = false
                        else if (page.externalShelf) page.selectTrack(card.index)
                    }
                }
            }
        }

        Text {
            y: 56 + Math.round(page.height * 0.42) + 26
            width: parent.width; horizontalAlignment: Text.AlignHCenter
            elide: Text.ElideRight; textFormat: Text.PlainText
            text: page.mediaReady && page.media.title
                ? page.media.title + (page.media.artist ? "   /   " + page.media.artist : "") : ""
            color: Theme.textPrimary; font.pixelSize: 22; font.weight: Font.DemiBold
        }

        Row {
            anchors.horizontalCenter: parent.horizontalCenter
            anchors.bottom: parent.bottom; anchors.bottomMargin: 18
            spacing: 40
            MediaTransport {
                width: 420; compact: true
                controller: page.controller
                media: page.media
                onCommandSent: method => page.flip(method)
            }
            VolumeControl {
                width: 340; compact: true
                anchors.verticalCenter: parent.verticalCenter
                controller: page.controller
                audio: page.audio
            }
        }
    }
}
