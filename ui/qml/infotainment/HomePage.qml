import QtQuick

// Home dashboard (previews/layout-preview-v2.png):
//   left   : info column (~30 %): notifications, fuel + battery + temperature, music player.
//   right  : navigation map card (~70 %). main.qml reparents the single
//            NavigationPage instance into `mapSlot`.
// Every value is read from ClusterController / bluetoothStatus. When the
// backend does not provide a value, an unavailable/pending state is shown.
Item {
    id: home
    required property var controller
    property string mapStatus: ""
    property alias mapSlot: mapSlot
    signal openBattery()
    signal openMedia()
    signal openClimate()

    readonly property int sideGap: Theme.gap
    readonly property int infoWidth: 286
    readonly property int mapWidth: width - infoWidth - sideGap

    // ---- Controller data (same sources as MediaPage / TelemetryPage) ------
    readonly property var bt: controller.bluetoothStatus || ({})
    readonly property var pairing: bt.pairing || ({})
    readonly property var media: bt.media || ({})
    readonly property var audio: bt.volume || ({})
    readonly property var tel: controller.telephony || ({})
    readonly property var activeCall: tel.active_call || ({})
    readonly property bool sensorOk: controller.sensorValid || controller.boardReporting
    readonly property bool fuelOk: sensorOk && isFinite(controller.fuel)
    readonly property bool temperatureOk: isFinite(Number(controller.temperature))
    readonly property bool batteryPercentOk: isFinite(Number(controller.batteryPercent)) && Number(controller.batteryPercent) >= 0 && Number(controller.batteryPercent) <= 100

    readonly property bool mediaReady: controller.backendConnected && !!media.available
    readonly property bool mediaControlsEnabled: mediaReady && !media.busy
    // Real backend reports BlueZ "playback"; the desktop mock reports "playing".
    readonly property bool mediaPlaying: mediaReady &&
        (media.playing === true || String(media.playback || "").toLowerCase() === "playing")
    readonly property bool volumeAvailable: controller.backendConnected && !!audio.available
    readonly property bool volumeEnabled: volumeAvailable && !audio.busy
    readonly property int volumePercent: volumeAvailable && isFinite(Number(audio.percent))
        ? Math.max(0, Math.min(100, Math.round(Number(audio.percent)))) : 0
    readonly property bool muted: volumeAvailable && !!audio.muted

    // ---- Notifications built only from real connection / sensor states ----
    // severity: 3 error, 2 warning, 1 info, 0 normal
    readonly property var notices: {
        var c = controller, list = []
        function add(severity, icon, text) { list.push({ severity: severity, icon: icon, text: text }) }

        if (c.emergencyActive && c.emergencyMessage)
            add(3, "alert", c.emergencyMessage)
        if (!c.backendConnected)
            add(3, "link", "Backend offline · reconnecting")
        else
            add(0, "link", "Backend connected")

        if (c.backendConnected && tel.available && tel.has_active_call) {
            var who = activeCall.name && activeCall.name !== "Unknown" ? activeCall.name : (activeCall.number || "Unknown caller")
            var st = activeCall.state || ""
            add(st === "incoming" || st === "waiting" ? 2 : 1, "phone",
                (st === "incoming" || st === "waiting" ? "Incoming call · " : "Call " + st + " · ") + who)
        }

        const wp = uiSettings.transfer || {}
        if (wp.state === "receiving")
            add(1, "phone", "Wallpaper from phone" + (wp.total ? " \u00B7 " + Math.round(100 * wp.received / wp.total) + "%" : ""))
        else if (wp.state === "failed")
            add(2, "phone", "Wallpaper from phone failed \u00B7 see Settings")

        if (c.backendConnected && pairing.pending)
            add(2, "bluetooth", "Pairing request · confirm in System")

        if (!c.backendConnected)
            ;
        else if (!sensorOk)
            add(2, "fuel", "Fuel and battery sensors unavailable")
        else
            add(0, "fuel", c.boardReporting ? "ESP32 readings available" : "Fuel and battery sensors reporting")

        if (c.bleConnected)
            add(0, "phone", "Phone navigation linked")
        else
            add(2, "phone", "Phone navigation not connected")

        if (c.bleConnected) {
            if (c.positionValid) add(0, "gps", "GPS position valid")
            else add(1, "gps", "GPS position unavailable")
            if (c.navigationReady) add(0, "map", "Route guidance active")
            else add(1, "map", c.navStatus === "NO ACTIVE NAVIGATION" ? "No active navigation" : "Waiting for phone navigation")
        }

        if (c.backendConnected) {
            if (!bt.available) add(1, "bluetooth", "Bluetooth unavailable")
            else if (media.available) add(0, "music", "Bluetooth audio ready")
            else add(1, "music", bt.music_connection || "No music connection")
        }

        if (mapStatus === "Module load failed" || mapStatus === "Map error")
            add(2, "map", "Map renderer: " + mapStatus.toLowerCase())
        else if (mapStatus === "Disabled in preview")
            add(1, "map", "Map preview disabled")

        // Stable sort: highest severity first.
        for (var i = 0; i < list.length; ++i) list[i].order = i
        list.sort(function(a, b) { return b.severity - a.severity || a.order - b.order })
        return list
    }
    readonly property int alertCount: {
        var n = 0
        for (var i = 0; i < notices.length; ++i) if (notices[i].severity >= 2) ++n
        return n
    }
    function severityColor(s) {
        return s >= 3 ? Theme.stateError : s === 2 ? Theme.stateWarning : s === 1 ? Theme.stateInfo : Theme.stateOk
    }

    // ===================== Right: navigation ==============================
    Item {
        id: mapSlot
        x: home.infoWidth + home.sideGap; y: 0
        width: home.mapWidth
        height: home.height
    }

    // ===================== Left info column ================================
    Item {
        id: side
        x: 0
        width: home.infoWidth
        height: home.height

        readonly property int vehicleHeight: 100
        readonly property int playerHeight: 214
        readonly property int noticeHeight: height - vehicleHeight - playerHeight - 2 * home.sideGap

        // ---- Notifications (top) ----------------------------------
        GlassPanel {
            id: noticePanel
            width: parent.width
            height: side.noticeHeight
            Text {
                x: 18; y: 16
                text: "NOTIFICATIONS"
                color: Theme.label; font.pixelSize: 11; font.letterSpacing: Theme.captionSpacing
            }
            Row {
                anchors.right: parent.right; anchors.rightMargin: 18; y: 14
                spacing: 7
                Rectangle {
                    width: 8; height: 8; radius: 4; anchors.verticalCenter: parent.verticalCenter
                    color: home.alertCount > 0 ? home.severityColor(home.notices[0].severity) : Theme.accentGold
                }
                Text {
                    text: home.alertCount > 0 ? home.alertCount + (home.alertCount === 1 ? " ALERT" : " ALERTS") : "ALL NORMAL"
                    color: home.alertCount > 0 ? home.severityColor(home.notices[0].severity) : Theme.accentGold
                    font.pixelSize: 11; font.letterSpacing: Theme.captionSpacing
                }
            }
            ListView {
                id: noticeList
                x: 12; y: 38
                width: parent.width - 24
                height: parent.height - y - 10
                clip: true
                spacing: 2
                boundsBehavior: Flickable.StopAtBounds
                model: home.notices
                delegate: Item {
                    required property var modelData
                    width: noticeList.width
                    height: 24
                    Rectangle {
                        x: 6; width: 3; height: 16; radius: 1.5
                        anchors.verticalCenter: parent.verticalCenter
                        color: home.severityColor(modelData.severity)
                    }
                    CockpitIcon {
                        x: 18; width: 18; height: 18
                        anchors.verticalCenter: parent.verticalCenter
                        kind: modelData.severity >= 2 && modelData.icon === "link" ? "alert" : modelData.icon
                        ink: modelData.severity >= 2 ? home.severityColor(modelData.severity) : Theme.icon
                    }
                    Text {
                        x: 44; width: parent.width - 48
                        anchors.verticalCenter: parent.verticalCenter
                        elide: Text.ElideRight; textFormat: Text.PlainText
                        text: modelData.text
                        font.pixelSize: 12
                        color: modelData.severity >= 2 ? Theme.textPrimary : Theme.textSecondary
                    }
                }
            }
        }

        // ---- Fuel, battery, temperature (middle). Tap opens Vehicle sensors. ----
        component SensorTile: GlassPanel {
            id: tile
            property string label
            property bool ok
            property bool low
            property string value
            property string unit
            property real fill            // 0..1
            property color accent
            property string okCaption
            property string lowCaption
            signal tileClicked()
            width: (vehicleRow.width - 2 * vehicleRow.spacing) / 3
            height: vehicleRow.height
            Text { x: 12; y: 12; text: tile.label; color: Theme.label; font.pixelSize: 11; font.letterSpacing: Theme.captionSpacing }
            Row {
                x: 12; y: 30; spacing: 3
                Text { id: tileValue; text: tile.ok ? tile.value : ""; color: tile.low ? Theme.stateWarning : Theme.textPrimary; font.pixelSize: 26 }
                Text { visible: tile.ok; text: tile.unit; color: Theme.textSecondary; font.pixelSize: 13; anchors.baseline: tileValue.baseline }
            }
            Rectangle {
                x: 12; y: 70; width: parent.width - 24; height: 4; radius: 2; color: Theme.track
                Rectangle {
                    height: parent.height; radius: 2
                    width: tile.ok ? parent.width * Math.max(0, Math.min(1, tile.fill)) : 0
                    color: tile.low ? Theme.stateWarning : tile.accent
                }
            }
            Text {
                x: 12; y: 80; width: parent.width - 24; elide: Text.ElideRight
                text: !tile.ok ? "Unavailable" : tile.low ? tile.lowCaption : tile.okCaption
                color: tile.low ? Theme.stateWarning : Theme.textMuted; font.pixelSize: 10
            }
            MouseArea { anchors.fill: parent; onClicked: tile.tileClicked() }
        }
        Row {
            id: vehicleRow
            y: noticePanel.height + home.sideGap
            width: parent.width
            height: side.vehicleHeight
            spacing: home.sideGap

            SensorTile {
                label: "FUEL"; accent: Theme.accentGold
                ok: home.fuelOk; low: home.fuelOk && home.controller.lowFuel
                value: Math.round(Math.max(0, Math.min(100, home.controller.fuel))); unit: "%"
                fill: home.controller.fuel / 100
                okCaption: "Fuel level"; lowCaption: "Low fuel"
                onTileClicked: home.openBattery()
            }
            SensorTile {
                label: "BATTERY"; accent: Theme.accentEmerald
                ok: home.batteryPercentOk; low: home.batteryPercentOk && home.controller.batteryFault
                value: Math.round(Number(home.controller.batteryPercent)); unit: "%"
                fill: Number(home.controller.batteryPercent) / 100
                okCaption: "Charge"; lowCaption: "Low battery"
                onTileClicked: home.openBattery()
            }
            SensorTile {
                label: "TEMP"; accent: Theme.accentSky
                ok: home.temperatureOk; low: home.controller.temperatureHigh
                value: Math.round(Number(home.controller.temperature)); unit: "°C"
                fill: Number(home.controller.temperature) / 80     // bar spans 0-80 °C
                okCaption: "Temperature"; lowCaption: "Too hot"
                onTileClicked: home.openClimate()
            }
        }

        // ---- Music player (bottom) --------------------------------------
        // Tapping the cover / track info opens the Media page. The transport
        // and volume controls below keep their own touch areas, so they work
        // without navigating away from Home.
        GlassPanel {
            id: player
            y: vehicleRow.y + vehicleRow.height + home.sideGap
            width: parent.width
            height: side.playerHeight

            // Track info (tap -> Media page)
            Item {
                id: trackHeader
                x: 8; y: 6; width: parent.width - 16; height: 56
                Rectangle {
                    anchors.fill: parent; radius: 12
                    color: openMediaTouch.pressed ? Theme.buttonPressed : "transparent"
                }
                Rectangle {
                    id: artBox
                    x: 8; anchors.verticalCenter: parent.verticalCenter
                    width: 46; height: 46; radius: 10
                    color: Theme.card; border.width: 1; border.color: Theme.overlayBorder
                    clip: true
                    Image { id: homeCover; anchors.fill: parent; anchors.margins: 1; asynchronous: true; fillMode: Image.PreserveAspectCrop
                        source: home.mediaReady ? (home.media.artwork_url || "") : "" }
                    CockpitIcon { visible: homeCover.status !== Image.Ready; anchors.centerIn: parent; width: 24; height: 24; kind: "music"; ink: home.mediaReady ? Theme.icon : Theme.textMuted }
                }
                Column {
                    anchors.left: artBox.right; anchors.leftMargin: 12
                    anchors.right: chevron.left; anchors.rightMargin: 6
                    anchors.verticalCenter: parent.verticalCenter
                    spacing: 3
                    Text {
                        width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText
                        text: home.mediaReady ? (home.media.title || "Bluetooth audio") : "No media source"
                        color: Theme.textPrimary; font.pixelSize: 16; font.weight: Font.DemiBold
                    }
                    Text {
                        width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText
                        text: home.mediaReady ? (home.media.artist || "Artist unavailable")
                            : (home.controller.backendConnected ? (home.bt.music_connection || "Select a music phone in System") : "Backend offline")
                        color: Theme.textSecondary; font.pixelSize: 12
                    }
                }
                CockpitIcon {
                    id: chevron
                    anchors.right: parent.right; anchors.rightMargin: 4
                    anchors.verticalCenter: parent.verticalCenter
                    width: 16; height: 16; kind: "chevron"; ink: Theme.textMuted; glow: 0
                }
                MouseArea {
                    id: openMediaTouch
                    anchors.fill: parent
                    onClicked: home.openMedia()
                }
            }

            // Transport: shuffle, previous, play/pause, next, repeat + progress
            MediaTransport {
                id: homeTransport
                x: 14; y: 68
                width: parent.width - 28
                compact: true
                controller: home.controller
                media: home.media
            }

            // Volume: mute, -, slider, +, percentage
            VolumeControl {
                x: 8; y: homeTransport.y + homeTransport.height + 8
                width: parent.width - 20
                compact: true
                controller: home.controller
                audio: home.audio
            }

            Text {
                x: 16; anchors.bottom: parent.bottom; anchors.bottomMargin: 8; width: parent.width - 32
                elide: Text.ElideRight; textFormat: Text.PlainText
                text: !home.controller.backendConnected || !home.mediaReady ? "Media controls unavailable"
                    : home.media.busy ? "Applying…"
                    : (home.media.command_status || (home.mediaPlaying ? "Playing on Bluetooth" : "Paused"))
                    + (home.volumeAvailable ? "" : " · speaker volume unavailable")
                color: Theme.textMuted; font.pixelSize: 11
            }
        }
    }
}
