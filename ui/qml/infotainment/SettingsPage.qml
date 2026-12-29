import QtQuick

Rectangle {
    id: page
    required property var controller
    property string mapStatus: "Unavailable"
    property var bt: controller.bluetoothStatus
    property var pairing: bt.pairing || ({})
    property string forgetAddress: ""
    property string forgetName: ""
    property var pictures: []            // own pictures: [{url, name}]
    property string deleteUrl: ""         // own picture waiting for "Delete?"
    property string deleteName: ""
    readonly property var albumMedia: (bt && bt.media) || ({})
    readonly property string albumArt: controller.backendConnected && albumMedia.available ? (albumMedia.artwork_url || "") : ""
    Component.onCompleted: pictures = uiSettings.pictures()
    onVisibleChanged: if (visible) pictures = uiSettings.pictures(); else {
        forgetAddress = ""
        deleteUrl = ""
        if (pairing.active) controller.closePhonePairing()
    }
    Connections {
        target: uiSettings
        function onPicturesChanged() { page.pictures = uiSettings.pictures() }
    }
    function deletePicture() {
        if (Theme.backdrop === "picture" && Theme.backdropImage === deleteUrl) {
            Theme.backdrop = "plain"
            Theme.backdropImage = ""
        }
        uiSettings.deletePicture(deleteUrl)
        deleteUrl = ""
    }
    readonly property var transfer: uiSettings.transfer || ({})
    readonly property string transferText: {
        const t = transfer, name = t.name ? "\u201C" + t.name + "\u201D" : "picture"
        if (t.state === "receiving")
            return "Receiving " + name + " from your phone\u2026 " + (t.total ? Math.round(100 * t.received / t.total) + "%" : "")
        if (t.state === "saved") return "Saved " + name + ". Tap it below to use it."
        if (t.state === "failed") return "Could not receive " + name + ": " + ({
            too_large: "picture too big (max 400 KB)", checksum: "it arrived damaged, send it again",
            not_jpeg: "not a JPEG picture", timeout: "the phone stopped sending",
            storage_full: "30 pictures already, delete one first", bad_header: "the app sent a bad header",
            bad_packet: "the app sent a bad packet" }[t.reason] || "unknown error")
        return ""
    }
    color: Theme.panel; radius: Theme.radius; border.width: 1; border.color: Theme.panelBorder
    property int section: 0
    readonly property var names: ["Assistant","Modes","Phone","Audio","Devices","System"]
    readonly property var symbols: ["mic","sun","phone","volume","bluetooth","settings"]
    function openSection(n) {
        if (n<0 || n>=names.length || page.forgetAddress || page.deleteUrl) return
        if (pairing.active && n!==(pairing.speaker_mode ? 3 : 2)) return
        section=n
        sheet.cancelFlick()
        sheet.contentY=0
    }
    onSectionChanged: sheet.contentY=0
    Connections {
        target: page
        function onPairingChanged() {
            if (page.pairing.active && page.visible) page.section=page.pairing.speaker_mode ? 3 : 2
        }
    }
    Rectangle {
        id: rail
        x: 10; y: 10; height: parent.height-20; width: Math.round(parent.width*.235)
        radius: 16; color: Theme.panelSolid
        Text { x: 22; y: 16; text: "Settings"; font.pixelSize: 25; font.weight: Font.DemiBold; color: Theme.textPrimary }
        Column {
            x: 9; y: 61; width: parent.width-18; spacing: 4
            Repeater {
                model: page.names
                Rectangle {
                    required property int index
                    required property string modelData
                    objectName: "section"+index
                    readonly property bool chosen: page.section===index
                    width: parent.width; height: Math.floor((rail.height-92)/6); radius: 11
                    color: chosen ? Theme.selectedFill : nav.pressed ? Theme.buttonFill : "transparent"
                    opacity: nav.enabled ? 1 : .45
                    Rectangle { visible: parent.chosen; width: 3; height: parent.height*.47; radius: 2; anchors.verticalCenter: parent.verticalCenter; color: Theme.accentGold }
                    CockpitIcon { x: 15; width: 22; height: 22; anchors.verticalCenter: parent.verticalCenter; kind: page.symbols[parent.index]; ink: parent.chosen ? Theme.accentGold : Theme.textSecondary }
                    Text { x: 52; anchors.verticalCenter: parent.verticalCenter; font.pixelSize: 17; font.weight: parent.chosen ? Font.DemiBold : Font.Normal
                        text: parent.modelData; color: parent.chosen ? Theme.accentGold : Theme.textPrimary }
                    MouseArea { id: nav; anchors.fill: parent; enabled: !page.pairing.active || parent.chosen; onClicked: page.openSection(parent.index) }
                }
            }
        }
    }
    Text { x: rail.width+36; y: 21; font.pixelSize: 25; font.weight: Font.DemiBold; color: Theme.textPrimary; text: page.section===0 ? "Starlo" : page.names[page.section] }
    Text { anchors.right: parent.right; anchors.rightMargin: 25; y: 27; color: page.controller.backendConnected ? Theme.accentEmerald : Theme.textSecondary
        font.pixelSize: 14; text: page.controller.backendConnected ? "●   Cluster connected" : "●   Cluster offline" }
    Flickable {
        id: sheet
        x: rail.width+36; y: 68; width: parent.width-x-26; height: parent.height-y-14
        contentWidth: width; contentHeight: panel.implicitHeight
        clip: true; boundsBehavior: Flickable.StopAtBounds
        Column {
            id: panel; width: parent.width; spacing: 0
            Column {
                width: panel.width; spacing: 14; visible: page.section===0
                NovaPicker { width: parent.width; selected: Theme.novaSkin; onChosen: skin => Theme.novaSkin = skin }

            Rectangle {
                objectName: "wakeSwitch"
                width: panel.width; height: 62; radius: 14
                color: Theme.buttonFill
                Text {
                    anchors.left: parent.left; anchors.leftMargin: 16; anchors.verticalCenter: parent.verticalCenter
                    text: "Wake with Starlo  ·  " + (!offlinePanel.nova ? "Off" : offlinePanel.armed ? "Listening locally" : "Paused")
                    color: Theme.textPrimary; font.pixelSize: 17
                }
                Rectangle {
                    anchors.right: parent.right; anchors.rightMargin: 14; anchors.verticalCenter: parent.verticalCenter
                    width: 64; height: 34; radius: 17
                    color: offlinePanel.nova ? "#51F5CD" : "#647287"
                    Rectangle { x: offlinePanel.nova ? 34 : 4; y: 4; width: 26; height: 26; radius: 13; color: "#101820" }
                }
                MouseArea { anchors.fill: parent; onClicked: offlinePanel.toggleNova() }
            }
                Rectangle {
                    width: panel.width; height: 92; radius: 13; color: Theme.card
                    Text { x: 16; y: 13; text: "Tap once to ask   ·   Hold to chat   ·   Tap again to stop"; color: Theme.textPrimary; font.pixelSize: 16 }
                    Text { x: 16; y: 45; width: parent.width-32; wrapMode: Text.WordWrap; font.pixelSize: 14; color: Theme.textSecondary
                        text: "Say “Starlo” with wake enabled. Try “Give me a vehicle update” or “Open audio settings”." }
                }
            }

            Column { width: panel.width; spacing: 12; visible: page.section===1
            Flow {
                width: parent.width; spacing: 10
                Repeater {
                    model: [
                        { id: "plain",  label: Theme.dark ? "Night Indigo" : "Plum Glow" },
                        { id: "starlo", label: "Starlo" }, { id: "silk", label: "Silk" },
                        { id: "aurora", label: "Aurora" },
                        { id: "sunset", label: "Sunset" },
                        { id: "album",  label: "Album cover" },
                        { id: "picture", image: Qt.resolvedUrl("../../assets/backdrops/dusk.jpg"), label: "Dusk peaks" },
                        { id: "picture", image: Qt.resolvedUrl("../../assets/backdrops/lagoon.jpg"), label: "Lagoon" },
                        { id: "picture", image: Qt.resolvedUrl("../../assets/backdrops/ember.jpg"), label: "Ember" }
                    ].concat(page.pictures.map(p => ({ id: "picture", image: p.url, label: p.name, own: true })))
                    delegate: Column {
                        id: tile
                        required property var modelData
                        readonly property bool chosen: Theme.backdrop === modelData.id &&
                            (modelData.id !== "picture" || Theme.backdropImage === String(modelData.image))
                        spacing: 4
                        Rectangle {
                            width: 104; height: 62; radius: 10; clip: true
                            color: tile.modelData.id==="starlo" ? "#181335" : Theme.bg
                            NovaFace { anchors.centerIn: parent; width: 54; height: 54; visible: tile.modelData.id==="starlo"; skin: Theme.novaSkin }
                            border.width: tile.chosen ? 2 : 1
                            border.color: tile.chosen ? Theme.accentGold : Theme.overlayBorder
                            gradient: tile.modelData.id === "aurora" ? auroraSwatch
                                    : tile.modelData.id === "sunset" ? sunsetSwatch : null
                            Image {
                                anchors.fill: parent; anchors.margins: 2
                                visible: tile.modelData.id === "silk" || tile.modelData.id === "picture" || tile.modelData.id === "album"
                                source: tile.modelData.id === "silk" ? "silk.png"
                                      : tile.modelData.id === "picture" ? tile.modelData.image
                                      : page.albumArt
                                fillMode: tile.modelData.id === "silk" ? Image.Stretch : Image.PreserveAspectCrop
                                sourceSize.width: 208; asynchronous: true
                            }
                            CockpitIcon {
                                visible: tile.modelData.id === "album" && page.albumArt === ""
                                anchors.centerIn: parent; width: 22; height: 22; kind: "music"; glow: 0
                            }
                            MouseArea {
                                anchors.fill: parent
                                onClicked: {
                                    if (tile.modelData.id === "picture") Theme.backdropImage = String(tile.modelData.image)
                                    Theme.backdrop = tile.modelData.id
                                }
                            }
                            Rectangle {   // delete own picture
                                visible: !!tile.modelData.own
                                anchors.top: parent.top; anchors.right: parent.right; anchors.margins: 4
                                width: 24; height: 24; radius: 12
                                color: Qt.rgba(0, 0, 0, 0.55); border.width: 1; border.color: Theme.overlayBorder
                                Text { anchors.centerIn: parent; text: "\u00D7"; color: "white"; font.pixelSize: 17 }
                                MouseArea {
                                    anchors.fill: parent; anchors.margins: -6
                                    onClicked: { page.deleteUrl = tile.modelData.image; page.deleteName = tile.modelData.label }
                                }
                            }
                        }
                        Text {
                            width: 104; horizontalAlignment: Text.AlignHCenter; elide: Text.ElideRight
                            text: tile.modelData.label
                            color: tile.chosen ? Theme.accentGold : Theme.textSecondary; font.pixelSize: 12
                        }
                    }
                }
            }
            Row {   // "Delete?" for an own picture
                visible: page.deleteUrl !== ""
                spacing: 12
                Text { anchors.verticalCenter: parent.verticalCenter; textFormat: Text.PlainText
                    text: "Delete \u201C" + page.deleteName + "\u201D?"; color: Theme.textPrimary; font.pixelSize: 15 }
                Rectangle {
                    width: 110; height: 40; radius: 8; color: Theme.stateError
                    Text { anchors.centerIn: parent; text: "Delete"; color: "white"; font.pixelSize: 14 }
                    MouseArea { anchors.fill: parent; onClicked: page.deletePicture() }
                }
                Rectangle {
                    width: 110; height: 40; radius: 8; color: Theme.card
                    Text { anchors.centerIn: parent; text: "Keep"; color: Theme.textPrimary; font.pixelSize: 14 }
                    MouseArea { anchors.fill: parent; onClicked: page.deleteUrl = "" }
                }
            }
            Rectangle {   // picture coming from the phone app
                visible: page.transferText !== ""
                width: parent.width; height: 52; radius: 10
                color: Theme.card
                border.width: 1; border.color: page.transfer.state === "failed" ? Theme.stateError : Theme.overlayBorder
                Text {
                    x: 14; y: 9; width: parent.width - 28; elide: Text.ElideRight; textFormat: Text.PlainText
                    text: page.transferText
                    color: page.transfer.state === "failed" ? Theme.stateError : Theme.textPrimary; font.pixelSize: 14
                }
                Rectangle {
                    x: 14; y: 34; width: parent.width - 28; height: 5; radius: 2.5; color: Theme.track
                    Rectangle {
                        height: parent.height; radius: parent.radius
                        width: page.transfer.total ? parent.width * Math.min(1, page.transfer.received / page.transfer.total) : 0
                        color: page.transfer.state === "failed" ? Theme.stateError : Theme.accentEmerald
                        Behavior on width { NumberAnimation { duration: 400 } }
                    }
                }
            }
            Text {
                width: parent.width; wrapMode: Text.Wrap; textFormat: Text.PlainText
                text: "Own pictures: copy JPG or PNG files into " + uiSettings.picturesFolder + "."
                color: Theme.label; font.pixelSize: 13
            }
            Gradient {
                id: auroraSwatch
                GradientStop { position: 0.0; color: "#3B1A6E" }
                GradientStop { position: 0.55; color: "#8A2A78" }
                GradientStop { position: 1.0; color: "#1F8A7E" }
            }
            Gradient {
                id: sunsetSwatch
                GradientStop { position: 0.0; color: "#4A1240" }
                GradientStop { position: 0.6; color: "#B23A52" }
                GradientStop { position: 1.0; color: "#F2A65A" }
            }
            }
            Column { width: panel.width; spacing: 12; visible: page.section===2
            Text { width: parent.width; wrapMode: Text.WordWrap; color: Theme.textSecondary; font.pixelSize: 14
                text: "Add phone to pair. Confirm matching digits on both screens. Switching phones moves calls, music, navigation and the app together." }

            Text {
                width: panel.width; wrapMode: Text.WordWrap; font.pixelSize: 15
                color: page.bt.available ? Theme.textPrimary : Theme.accentGold
                text: !page.controller.backendConnected ? "Waiting for cockpit backend" :
                      !page.bt.available ? "Bluetooth list unavailable. Keep existing pairings." :
                      "Saved devices: " + (page.bt.devices || []).length + "   ·   Connected: " +
                      (page.bt.devices || []).filter(function(d){return d.connected}).length
            }
            Row {
                spacing: 10
                Rectangle {
                    width: 190; height: 48; radius: 8
                    color: page.pairing.active ? Theme.buttonDisabled : Theme.buttonFill
                    Text { anchors.centerIn: parent; color: Theme.textPrimary; font.pixelSize: 16; text: page.pairing.active ? "Close pairing" : "Add phone" }
                    MouseArea { anchors.fill: parent; enabled: page.controller.backendConnected && !!page.pairing.available
                        onClicked: page.pairing.active ? page.controller.closePhonePairing() : page.controller.beginPhonePairing() }
                }
                Text { width: Math.max(100, panel.width - 200); height: 48; verticalAlignment: Text.AlignVCenter; wrapMode: Text.WordWrap
                    text: page.pairing.status || "Pairing unavailable"; color: Theme.textSecondary; font.pixelSize: 13 }
            }
            Text {
                visible: !!page.pairing.active && !page.pairing.speaker_mode
                text: "Available phones"
                font.pixelSize: 20
                font.weight: Font.DemiBold
                color: Theme.textPrimary
            }

            Text {
                width: panel.width
                visible: !!page.pairing.active && !page.pairing.speaker_mode
                wrapMode: Text.WordWrap
                font.pixelSize: 13
                color: Theme.textSecondary
                text: "Select Visteon-Cluster on your phone or choose the phone below. Start pairing on one screen only."
            }

            Repeater {
                model: page.pairing.active && page.pairing.phone_scanning
                       ? (page.bt.phone_candidates || []) : []

                delegate: Rectangle {
                    required property var modelData
                    width: panel.width
                    height: 62
                    radius: 8
                    color: Theme.card

                    Column {
                        anchors.left: parent.left
                        anchors.leftMargin: 12
                        anchors.right: phonePairButton.left
                        anchors.rightMargin: 8
                        anchors.verticalCenter: parent.verticalCenter
                        spacing: 4

                        Text {
                            width: parent.width
                            text: modelData.name
                            elide: Text.ElideRight
                            color: Theme.textPrimary
                            font.pixelSize: 16
                        }

                        Text {
                            text: modelData.address
                            color: Theme.textSecondary
                            font.pixelSize: 12
                        }
                    }

                    Rectangle {
                        id: phonePairButton
                        anchors.right: parent.right
                        anchors.rightMargin: 10
                        anchors.verticalCenter: parent.verticalCenter
                        width: 130
                        height: 44
                        radius: 8

                        color: phonePairMouse.enabled
                               ? Theme.buttonFill : Theme.buttonDisabled

                        Text {
                            anchors.centerIn: parent
                            text: "Pair phone"
                            font.pixelSize: 14
                            color: Theme.textPrimary
                        }

                        MouseArea {
                            id: phonePairMouse
                            anchors.fill: parent
                            enabled: page.controller.backendConnected
                                     && !!page.pairing.ready
                                     && !!page.pairing.phone_scanning
                                     && !page.pairing.phone_pairing
                                     && !page.pairing.pending

                            onClicked: page.controller.pairPhone(modelData.address)
                        }
                    }
                }
            }

            Text { text: "One active phone"; font.pixelSize: 16; color: Theme.textSecondary }
            Text { width: parent.width; wrapMode: Text.WordWrap; font.pixelSize: 13; color: Theme.textSecondary
                text: !page.bt.available ? "Bluetooth inventory unavailable" : (page.bt.status || "Choose your phone below. No phone is authorized automatically.") }
            Repeater {
                model: page.bt.devices || []
                delegate: Rectangle {
                    required property var modelData
                    width: panel.width; height: 62; radius: 8
                    color: modelData.selected ? Theme.selectedFill : Theme.card
                    Column {
                        anchors.left: parent.left; anchors.leftMargin: 12; anchors.right: action.left; anchors.rightMargin: 8
                        anchors.verticalCenter: parent.verticalCenter; spacing: 3
                        Text { width: parent.width; elide: Text.ElideRight; text: modelData.name; color: Theme.textPrimary; font.pixelSize: 16 }
                        Text { text: (modelData.connected ? "Connected" : "Saved / offline") + "  ·  " + modelData.address; font.pixelSize: 12; color: Theme.textSecondary }
                    }
                    Rectangle {
                        id: action; anchors.right: parent.right; anchors.rightMargin: 10; anchors.verticalCenter: parent.verticalCenter
                        width: 160; height: 42; radius: 8
                        color: modelData.eligible && !modelData.selected ? Theme.buttonFill : Theme.buttonDisabled
                        Text { anchors.centerIn: parent; font.pixelSize: 13; color: Theme.textPrimary
                            text: modelData.selected ? "Selected" : (modelData.eligible ? "Use phone" : "Not eligible") }
                        MouseArea { anchors.fill: parent; enabled: page.controller.backendConnected && modelData.eligible && !modelData.selected
                            onClicked: page.controller.selectNavigationPhone(modelData.address) }
                    }
                }
            }
            Rectangle {
                width: 210; height: 42; radius: 8; color: Theme.buttonDisabled
                visible: !!page.bt.selected
                Text { anchors.centerIn: parent; text: "Clear active phone"; font.pixelSize: 13; color: Theme.textPrimary }
                MouseArea { anchors.fill: parent; enabled: page.controller.backendConnected; onClicked: page.controller.selectNavigationPhone("") }
            }
            }
            Column { width: panel.width; spacing: 12; visible: page.section===3
            Text { text: "Speaker output"; font.pixelSize: 20; color: Theme.textPrimary }
            Row {
                spacing: 12
                Repeater {
                    model: [{value: "aux", label: "AUX"}, {value: "bluetooth", label: "Bluetooth"}]
                    Rectangle {
                        required property var modelData
                        width: 160; height: 48; radius: 8
                        color: page.bt.output_mode === modelData.value ? Theme.accentGold : Theme.buttonFill
                        Text { anchors.centerIn: parent; text: parent.modelData.label
                            color: page.bt.output_mode === parent.modelData.value ? "#161616" : Theme.textPrimary }
                        MouseArea { anchors.fill: parent; enabled: page.controller.backendConnected && !page.controller.telephony.has_active_call && !page.controller.telephony.dial_pending
                            onClicked: page.controller.selectAudioOutput(parent.modelData.value) }
                    }
                }
            }
            Text { width: panel.width; wrapMode: Text.WordWrap; color: Theme.textSecondary; font.pixelSize: 13
                text: page.bt.output_mode === "aux" ? "Connect the Pi audio jack to the speaker AUX input. Bluetooth speaker audio is released."
                      : page.bt.output_mode === "bluetooth" ? "Sound uses the approved Bluetooth speaker." : "Waiting for audio output status." }
            Row {
                spacing: 10
                Rectangle {
                    width: 190; height: 48; radius: 8
                    color: page.pairing.active ? Theme.buttonDisabled : Theme.buttonFill
                    Text { anchors.centerIn: parent; color: Theme.textPrimary; font.pixelSize: 16
                        text: page.pairing.speaker_mode ? "Cancel speaker setup" : "Add speaker" }
                    MouseArea { anchors.fill: parent
                        enabled: page.controller.backendConnected && !!page.pairing.available && (!page.pairing.active || !!page.pairing.speaker_mode)
                        onClicked: page.pairing.speaker_mode ? page.controller.closePhonePairing() : page.controller.beginSpeakerScan() }
                }
                Text { width: Math.max(100, panel.width - 200); height: 48; verticalAlignment: Text.AlignVCenter; wrapMode: Text.WordWrap
                    text: page.pairing.status || "Search for a Bluetooth speaker"; color: Theme.textSecondary; font.pixelSize: 13 }
            }
            Text { width: parent.width; wrapMode: Text.WordWrap; visible: !!page.pairing.scanning; font.pixelSize: 13; color: Theme.textSecondary
                text: "Possible audio devices. Choose only your own speaker in pairing mode." }
            Repeater {
                model: page.bt.speaker_candidates || []
                delegate: Rectangle {
                    required property var modelData
                    width: panel.width; height: 58; radius: 8; color: Theme.card
                    Text { anchors.left: parent.left; anchors.leftMargin: 12; anchors.right: pairButton.left; anchors.rightMargin: 8; anchors.verticalCenter: parent.verticalCenter
                        text: modelData.name + "  ·  " + modelData.address; elide: Text.ElideRight; color: Theme.textPrimary; font.pixelSize: 14 }
                    Rectangle {
                        id: pairButton; anchors.right: parent.right; anchors.rightMargin: 10; anchors.verticalCenter: parent.verticalCenter
                        width: 130; height: 44; radius: 8; color: Theme.buttonFill
                        Text { anchors.centerIn: parent; text: "Pair speaker"; font.pixelSize: 14; color: Theme.textPrimary }
                        MouseArea { anchors.fill: parent; enabled: page.controller.backendConnected && !!page.pairing.scanning && !page.pairing.speaker_pairing
                            onClicked: page.controller.pairSpeaker(modelData.address) }
                    }
                }
            }
            Text { text: "Bluetooth speakers"; font.pixelSize: 20; font.weight: Font.DemiBold; color: Theme.textPrimary }
            Text { width: parent.width; wrapMode: Text.WordWrap; font.pixelSize: 13; color: Theme.textSecondary
                text: page.bt.audio_status || "Music uses the active phone. Choose a separate speaker below." }
            Text { width: parent.width; wrapMode: Text.WordWrap; font.pixelSize: 13; color: Theme.textSecondary
                text: "Music: " + (page.bt.music_connection || "Waiting") + "  ·  Speaker: " + (page.bt.speaker_connection || "Waiting") }
            Text { width: parent.width; wrapMode: Text.WordWrap; font.pixelSize: 13; color: Theme.textSecondary
                text: page.bt.routing_status || "Audio routing waiting" }
            Repeater {
                model: (page.bt.devices || []).filter(function(d) { return d.speaker_eligible && !d.music_eligible })
                delegate: Rectangle {
                    required property var modelData
                    width: panel.width; height: 58; radius: 8; color: Theme.card
                    Text { anchors.left: parent.left; anchors.leftMargin: 12; anchors.right: audioAction.left; anchors.rightMargin: 8; anchors.verticalCenter: parent.verticalCenter; elide: Text.ElideRight; text: modelData.name; color: Theme.textPrimary; font.pixelSize: 15 }
                    Rectangle {
                        id: audioAction
                        property bool output: modelData.speaker_eligible && !modelData.music_eligible
                        property bool approved: output ? modelData.speaker_selected : modelData.music_selected
                        anchors.right: parent.right; anchors.rightMargin: 10; anchors.verticalCenter: parent.verticalCenter
                        width: 194; height: 44; radius: 8; color: approved ? Theme.selectedFill : Theme.buttonFill
                        Text { anchors.centerIn: parent; text: audioAction.approved ? "Disconnect / clear" : audioAction.output ? "Approve speaker" : "Approve music phone"; font.pixelSize: 13; color: Theme.textPrimary }
                        MouseArea { anchors.fill: parent; enabled: page.controller.backendConnected && page.bt.available
                            onClicked: page.controller.selectAudioDevice(audioAction.approved ? "" : modelData.address, audioAction.output) }
                    }
                }
            }
            }
            Column { width: panel.width; spacing: 12; visible: page.section===4
            Text { width: parent.width; wrapMode: Text.WordWrap; font.pixelSize: 13; color: Theme.textSecondary
                text: page.bt.forget_status || "Forget removes the bond and all selected roles for that device. Disconnecting from Audio keeps the pairing." }
            Repeater {
                model: page.bt.devices || []
                delegate: Rectangle {
                    required property var modelData
                    width: panel.width; height: 60; radius: 8; color: Theme.card
                    Column {
                        anchors.left: parent.left; anchors.leftMargin: 12; anchors.right: forgetButton.left; anchors.rightMargin: 8
                        anchors.verticalCenter: parent.verticalCenter; spacing: 3
                        Text { width: parent.width; elide: Text.ElideRight; text: modelData.name; color: Theme.textPrimary; font.pixelSize: 15 }
                        Text { text: modelData.address + (modelData.connected ? " · Connected" : " · Saved"); color: Theme.textSecondary; font.pixelSize: 12 }
                    }
                    Rectangle {
                        id: forgetButton; anchors.right: parent.right; anchors.rightMargin: 10; anchors.verticalCenter: parent.verticalCenter
                        width: 120; height: 44; radius: 8; color: forgetArea.enabled ? Theme.dangerFill : Theme.buttonDisabled
                        Text { anchors.centerIn: parent; text: "Forget"; color: Theme.textPrimary; font.pixelSize: 14 }
                        MouseArea { id: forgetArea; anchors.fill: parent
                            enabled: page.controller.backendConnected && !!modelData.forget_eligible && !page.pairing.active && !page.bt.forgetting
                            onClicked: { page.forgetName = modelData.name; page.forgetAddress = modelData.address }
                        }
                    }
                }
            }
            }
            Column { width: panel.width; spacing: 12; visible: page.section===5
            Repeater {
                model: [
                    {name:"Local backend", value:page.controller.backendConnected ? "Connected" : "Disconnected"},
                    {name:"Phone navigation", value:page.controller.bleConnected ? "Authorized link" : "Disconnected"},
                    {name:"ESP32 telemetry", value:!page.controller.backendConnected ? "Offline" : page.controller.sensorValid ? "Live" : page.controller.boardReporting ? "Partial readings" : "Waiting for sensor"},
                    {name:"MapLibre renderer", value:page.mapStatus},
                    {name:"Bluetooth media", value:page.controller.backendConnected && page.albumMedia.available ? "Available" : "Unavailable"}
                ]
                delegate: Rectangle {
                    required property var modelData
                    width: panel.width; height: 43; radius: 8; color: Theme.card
                    Text { anchors.left: parent.left; anchors.leftMargin: 12; anchors.verticalCenter: parent.verticalCenter; text: modelData.name; font.pixelSize: 14; color: Theme.textPrimary }
                    Text { anchors.right: parent.right; anchors.rightMargin: 12; anchors.verticalCenter: parent.verticalCenter; text: modelData.value; font.pixelSize: 13; color: Theme.textSecondary }
                }
            }
            Row {
                spacing: 12
                property string confirmAction: ""
                onVisibleChanged: if (!visible) confirmAction = ""
                Rectangle {
                    width: 180; height: 48; radius: 8
                    color: Theme.dangerFill
                    Text { anchors.centerIn: parent; color: Theme.textPrimary; text: parent.parent.confirmAction === "shutdown" ? "Confirm shutdown" : "Power off" }
                    MouseArea {
                        anchors.fill: parent
                        enabled: !systemPower.pending
                        onClicked: {
                            if (parent.parent.confirmAction === "shutdown") {
                                parent.parent.confirmAction = ""
                                systemPower.shutdown()
                            } else {
                                parent.parent.confirmAction = "shutdown"
                            }
                        }
                    }
                }
                Rectangle {
                    width: 180; height: 48; radius: 8
                    color: Theme.buttonFill
                    Text { anchors.centerIn: parent; color: Theme.textPrimary; text: parent.parent.confirmAction === "reboot" ? "Confirm restart" : "Restart" }
                    MouseArea {
                        anchors.fill: parent
                        enabled: !systemPower.pending
                        onClicked: {
                            if (parent.parent.confirmAction === "reboot") {
                                parent.parent.confirmAction = ""
                                systemPower.reboot()
                            } else {
                                parent.parent.confirmAction = "reboot"
                            }
                        }
                    }
                }
                Rectangle {
                    visible: parent.confirmAction !== ""
                    width: 100; height: 48; radius: 8; color: Theme.buttonDisabled
                    Text { anchors.centerIn: parent; color: Theme.textPrimary; text: "Cancel" }
                    MouseArea { anchors.fill: parent; onClicked: parent.parent.confirmAction = "" }
                }
                }
            Text { width: parent.width; wrapMode: Text.WordWrap; color: Theme.textPrimary; text: systemPower.status || ""; visible: !!text
            }
            }
        }
    }
    Rectangle {
        x: sheet.x+sheet.width+9; width: 4; radius: 2; color: Theme.accentGold
        visible: sheet.contentHeight>sheet.height
        height: Math.max(25,sheet.height*sheet.visibleArea.heightRatio)
        y: sheet.y+sheet.visibleArea.yPosition*sheet.height
    }
    Rectangle {
        anchors.fill: parent; z: 90; color: Theme.scrim
        visible: page.forgetAddress !== "" && page.controller.backendConnected && !page.pairing.pending
        MouseArea { anchors.fill: parent }
        Rectangle {
            anchors.centerIn: parent; width: Math.min(parent.width - 32, 480); height: 220; radius: 14; color: Theme.dialog
            Column {
                anchors.fill: parent; anchors.margins: 18; spacing: 12
                Text { width: parent.width; horizontalAlignment: Text.AlignHCenter; text: "Forget Bluetooth device?"; color: Theme.textPrimary; font.pixelSize: 22 }
                Text { width: parent.width; wrapMode: Text.WordWrap; horizontalAlignment: Text.AlignHCenter
                    text: page.forgetName + "\n" + page.forgetAddress + "\nMusic and navigation permissions for this device will be removed. Pair again to use it."; color: Theme.textPrimary; font.pixelSize: 15 }
                Row {
                    anchors.horizontalCenter: parent.horizontalCenter; spacing: 14
                    Repeater {
                        model: ["Cancel", "Forget"]
                        delegate: Rectangle {
                            required property string modelData
                            width: 135; height: 46; radius: 8; color: modelData === "Forget" ? Theme.dangerFill : Theme.buttonFill
                            Text { anchors.centerIn: parent; text: modelData; color: Theme.textPrimary; font.pixelSize: 16 }
                            MouseArea { anchors.fill: parent; onClicked: {
                                if (modelData === "Forget") page.controller.forgetDevice(page.forgetAddress)
                                page.forgetAddress = ""
                            } }
                        }
                    }
                }
            }
        }
    }
    // Modal numeric comparison, not an automatic approval.
    Rectangle {
        anchors.fill: parent; z: 100; color: Theme.scrim
        visible: page.controller.backendConnected && !!page.pairing.pending
        MouseArea { anchors.fill: parent }
        Rectangle {
            anchors.centerIn: parent; width: Math.min(parent.width - 32, 480); height: 240; radius: 14; color: Theme.dialog
            Column {
                anchors.fill: parent; anchors.margins: 18; spacing: 10
                Text { width: parent.width; horizontalAlignment: Text.AlignHCenter; text: "Confirm Bluetooth pairing"; font.pixelSize: 22; color: Theme.textPrimary }
                Text { width: parent.width; horizontalAlignment: Text.AlignHCenter; text: page.pairing.device || ""; color: Theme.textSecondary; font.pixelSize: 14 }
                Text { width: parent.width; horizontalAlignment: Text.AlignHCenter; text: page.pairing.passkey || ""; color: Theme.accentGold; font.pixelSize: 36; font.bold: true }
                Text { width: parent.width; horizontalAlignment: Text.AlignHCenter; wrapMode: Text.WordWrap; text: "Only confirm if the same six digits appear on the device you are pairing."; color: Theme.textPrimary; font.pixelSize: 14 }
                Row {
                    anchors.horizontalCenter: parent.horizontalCenter; spacing: 14
                    Repeater {
                        model: ["Reject", "Confirm"]
                        delegate: Rectangle {
                            required property string modelData
                            width: 135; height: 46; radius: 8; color: modelData === "Confirm" ? Theme.buttonFill : Theme.dangerFill
                            Text { anchors.centerIn: parent; text: modelData; color: Theme.textPrimary; font.pixelSize: 16 }
                            MouseArea { anchors.fill: parent; onClicked: page.controller.confirmPhonePairing(page.pairing.token, modelData === "Confirm") }
                        }
                    }
                }
            }
        }
    }
}
