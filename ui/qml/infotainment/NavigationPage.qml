import QtQuick

// Unified full-bleed (Maps tab) and compact (Home card) navigation view.
Rectangle {
    id: page
    required property var controller
    property bool compact: false
    property bool searchOpen: false
    readonly property bool phoneResultsVisible: visible && searchOpen && !searchPanel.offline
    function showVoiceSearch(place) {
        searchPanel.offline=false
        searchPanel.selected=-1
        searchPanel.query=place
        searchOpen=true
    }
    readonly property bool autoHide: visible && !compact && !searchOpen && !testMode
    property bool toolsExpired: false
    readonly property bool drivingFocus: autoHide && toolsExpired

    function revealTools() {
        dismissTools.stop()
        toolsExpired = false
        if (autoHide && !mapPress.active) dismissTools.start()
    }
    onAutoHideChanged: Qt.callLater(page.revealTools)

    Timer {
        id: dismissTools
        interval: 6000
        repeat: false
        onTriggered: page.toolsExpired = page.autoHide && !mapPress.active
    }

    Item {
        anchors.fill: parent
        z: 100
        PointHandler {
            id: mapPress
            onActiveChanged: page.revealTools()
        }
    }

    color: Theme.mapPlaceholder
    clip: true

    readonly property bool testMode: navigationTestEnabled && nativeMapEnabled
    readonly property string mapStatus: !nativeMapEnabled ? "Disabled in preview" :
        mapLoader.status === Loader.Error ? "Module load failed" :
        mapLoader.item ? mapLoader.item.statusText : "Initializing"
    signal exitGuidance()
    readonly property bool remoteGuidance: !page.testMode && page.controller.navigationReady
    readonly property bool endingTrip: endWait.running
    readonly property bool guiding: remoteGuidance && !endingTrip

    Loader {
        id: mapLoader
        anchors.fill: parent
        active: nativeMapEnabled
        source: "NativeMap.qml"
        onLoaded: {
            item.controller = page.controller
            item.suppressRoute = Qt.binding(function() { return page.endingTrip })
            item.hideTools = Qt.binding(function() { return page.drivingFocus })
            page.revealTools()
            item.fullGuidance = Qt.binding(function() { return page.guiding && !page.compact && !page.searchOpen })
            item.testMode = page.testMode
            item.controlsTop = 0
            item.safeTop = Qt.binding(function() { return page.compact ? 0 : 48 })
            item.safeBottom = Qt.binding(function() { return page.compact ? 0 : (page.drivingFocus ? 8 : 80) })
        }
    }

    Item {
        id: mapHost
        anchors.fill: parent
        visible: mapLoader.status !== Loader.Ready
        Column {
            anchors.centerIn: parent
            anchors.verticalCenterOffset: page.compact ? 40 : 30
            width: parent.width - 48
            spacing: 10
            CockpitIcon { width: 44; height: 44; kind: "map"; ink: Theme.label; anchors.horizontalCenter: parent.horizontalCenter }
            Text {
                width: parent.width; horizontalAlignment: Text.AlignHCenter; wrapMode: Text.WordWrap
                text: nativeMapEnabled ? (mapLoader.status === Loader.Error ? "Map module unavailable" : "Loading map") : "Map preview disabled"
                font.pixelSize: page.compact ? 20 : 26; font.weight: Font.DemiBold; color: Theme.textPrimary
            }
            Text {
                width: parent.width; horizontalAlignment: Text.AlignHCenter; wrapMode: Text.WordWrap
                text: nativeMapEnabled ? "Check the MapLibre runtime paths if loading fails." : "Enable the native map on the Raspberry Pi."
                font.pixelSize: 13; color: Theme.textSecondary
            }
        }
    }

    // CarPlay / Google Automotive + MBUX floating maneuver card.
    Item {
        id: turnCard
        x: page.compact ? 10 : 18
        y: page.compact ? 10 : 56
        z: 3
        readonly property bool small: page.compact || page.width < 580 || page.height < 380
        readonly property bool road: page.guiding && !!page.controller.navStreet
        readonly property string maneuver: page.guiding ? (page.controller.navManeuver || "") : ""
        readonly property string instruction: ({
            left: "Turn left in", right: "Turn right in", straight: "Continue for",
            roundabout: "Roundabout in", uturn: "U-turn in"
        })[maneuver] || "Maneuver unavailable"
        width: page.guiding
            ? Math.min(small ? 224 : 298, Math.max(170, page.width - 162))
            : Math.min(small ? 210 : 244, Math.max(166, page.width - 162))
        height: panel.height + (page.guiding ? (small ? 38 : 66) : 0)

        // Elevation shadow.
        Rectangle {
            anchors.fill: parent; anchors.topMargin: 6; anchors.bottomMargin: -5
            anchors.leftMargin: 2; anchors.rightMargin: -2
            radius: 20; color: "#42050c18"
        }
        // Lower ETA container.
        Rectangle {
            anchors.fill: parent; radius: 18
            color: Theme.dark ? "#eb0e1726" : "#ee112033"
            border.width: 1
            border.color: page.guiding ? "#4a4fdcc0" : "#447da8cc"
        }
        // Main maneuver header card.
        Rectangle {
            id: panel
            readonly property bool soon: page.guiding && page.controller.positionValid &&
                turnCard.maneuver!=="" && turnCard.maneuver!=="straight" && typeof trip.metrics.distance_m==="number" &&
                trip.metrics.distance_m>=0 && trip.metrics.distance_m<=100
            onSoonChanged: if (soon && page.visible && !turnCard.small) cue.restart()
            SequentialAnimation {
                id: cue
                NumberAnimation { target: sign; property:"scale"; to:1.095; duration:175; easing.type:Easing.OutQuad }
                NumberAnimation { target: sign; property:"scale"; to:1; duration:280; easing.type:Easing.InOutQuad }
            }
            width: parent.width
            height: page.guiding
                ? ((turnCard.small ? 72 : 86) + (turnCard.road ? streetName.implicitHeight + 12 : 0))
                : (turnCard.small ? 58 : 66)
            radius: 18
            gradient: Gradient {
                GradientStop { position: 0; color: page.guiding ? "#f213253a" : "#e8142236" }
                GradientStop { position: 1; color: "#f20c1524" }
            }
            border.width: 1
            border.color: page.guiding ? "#5c5eead4" : "#4884b0d6"

            // Subtle MBUX top specular rim.
            Rectangle {
                anchors.left: parent.left; anchors.right: parent.right; anchors.top: parent.top
                anchors.leftMargin: 18; anchors.rightMargin: 18; anchors.topMargin: 1
                height: 1
                color: page.guiding ? "#666cf3db" : "#38c8e2ff"
            }

            Rectangle {
                id: sign
                x: turnCard.small ? 10 : 14
                y: page.guiding ? (turnCard.small ? 10 : 14) : Math.round((panel.height - height) / 2)
                width: page.guiding ? (turnCard.small ? 50 : 58) : (turnCard.small ? 40 : 44)
                height: width
                radius: page.guiding ? 15 : 13
                gradient: Gradient {
                    GradientStop { position: 0; color: panel.soon ? "#ffd78c" : page.guiding ? "#2ce6b8" : "#243a54" }
                    GradientStop { position: 1; color: panel.soon ? "#efa443" : page.guiding ? "#0fa685" : "#18293d" }
                }
                border.width: 1
                border.color: panel.soon ? "#ffffe4a5" : page.guiding ? "#88b6fff0" : "#4080aed4"
                CockpitIcon {
                    anchors.centerIn: parent
                    width: parent.width * 0.68; height: width
                    kind: turnCard.instruction === "Maneuver unavailable" ? "map" : turnCard.maneuver
                    ink: page.guiding ? "#05221e" : Theme.accentGold
                    glow: 0
                }
            }

            Column {
                anchors.left: sign.right; anchors.leftMargin: turnCard.small ? 10 : 14
                anchors.right: parent.right; anchors.rightMargin: 12
                anchors.verticalCenter: sign.verticalCenter
                spacing: 1
                Text {
                    width: parent.width; elide: Text.ElideRight
                    text: page.testMode ? "BENCH TEST" : page.guiding ? turnCard.instruction : "Navigation"
                    color: panel.soon ? "#ffda93" : page.guiding ? "#8cfce6" : "#f4f8ff"
                    font.pixelSize: turnCard.small ? 13 : 15; font.weight: Font.DemiBold
                    minimumPixelSize: 11; fontSizeMode: Text.HorizontalFit
                }
                Text {
                    visible: page.guiding
                    width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText
                    text: page.controller.navDistance || "\u2014"
                    color: "#ffffff"; font.pixelSize: turnCard.small ? 28 : 35
                    font.weight: Font.Bold; minimumPixelSize: 18; fontSizeMode: Text.HorizontalFit
                }
                Text {
                    visible: !page.guiding
                    width: parent.width; wrapMode: Text.WordWrap; maximumLineCount: 2; elide: Text.ElideRight
                    text: page.endingTrip ? "Waiting for phone" : page.testMode ? "Synthetic positions only" : !page.controller.bleConnected ?
                          "Connect your phone" : page.controller.navStatus === "NO ACTIVE NAVIGATION" ?
                          "Ready for destination" : "Waiting for guidance"
                    color: "#b8cde2"; font.pixelSize: turnCard.small ? 11 : 12
                }
            }

            Text {
                id: streetName
                anchors.left: sign.left; anchors.right: parent.right; anchors.rightMargin: 12
                anchors.bottom: parent.bottom; anchors.bottomMargin: 10
                visible: turnCard.road
                text: page.controller.navStreet || ""; textFormat: Text.PlainText
                wrapMode: Text.Wrap; maximumLineCount: 2
                elide: Text.ElideRight; font.pixelSize: turnCard.small ? 14 : 15
                font.weight: Font.DemiBold; color: "#eff6ff"
            }
        }

        // Keep the compact card short enough for the Home tile.
        Item {
            id: trip
            visible: page.guiding
            anchors.top: panel.bottom
            anchors.bottom: parent.bottom
            width: turnCard.width
            readonly property var metrics: page.guiding ? (page.controller.driveInfo || {}) : ({})
            readonly property real total: mapLoader.item && mapLoader.item.liveRouteVisible ? mapLoader.item.routeLength : 0
            readonly property real fraction: isFinite(total) && total>0 && typeof metrics.remaining_m==="number" &&
                metrics.remaining_m>=0 && metrics.remaining_m<=total*1.12 ? Math.max(0,1-metrics.remaining_m/total) : -1
            readonly property string arrival: {
                var stamp=metrics.timestamp_ms, seconds=metrics.remaining_time_s
                if (!(typeof stamp==="number" && stamp>1577836800000 && stamp<4102444800000 &&
                      typeof seconds==="number" && seconds>=0 && seconds<86400)) return ""
                return Qt.formatTime(new Date(stamp+seconds*1000),"HH:mm")
            }
            readonly property bool detailed: !turnCard.small && arrival!==""
            Repeater {
                model: trip.detailed ? ["ARRIVAL", "TIME LEFT", "DISTANCE"] : ["TIME LEFT", "DISTANCE"]
                delegate: Column {
                    required property int index
                    required property string modelData
                    width: (trip.width-16)/(trip.detailed?3:2)
                    x: 8+index*width
                    y: turnCard.small ? 7 : 9
                    spacing: 2
                    Text {
                        visible: !turnCard.small
                        text: parent.modelData; color: "#afc5da"; font.pixelSize: 10; font.letterSpacing: 0.7
                        width: parent.width; horizontalAlignment: Text.AlignHCenter; font.weight: Font.DemiBold
                    }
                    Text {
                        width: parent.width; horizontalAlignment: Text.AlignHCenter
                        text: parent.modelData==="ARRIVAL" ? trip.arrival : parent.modelData==="TIME LEFT" ?
                            (page.controller.navEta || "—") : (page.controller.navRemaining || "—")
                        textFormat: Text.PlainText; elide: Text.ElideRight
                        font.pixelSize: turnCard.small ? 14 : 17; font.weight: Font.DemiBold
                        minimumPixelSize: 10; fontSizeMode: Text.HorizontalFit
                        color: parent.index===0 ? "#ffd48a" : "#f3f8ff"
                    }
                }
            }
            Rectangle {
                visible: trip.fraction>=0
                x: 19; width: parent.width-38; height: 4; radius: 2
                anchors.bottom: parent.bottom; anchors.bottomMargin: turnCard.small ? 7 : 13
                color: "#42566c"
                Rectangle {
                    width: parent.width*Math.max(0,trip.fraction);height:4;radius:2;color:"#46e3ca"
                    Behavior on width { enabled: trip.visible && trip.fraction>=0; NumberAnimation { duration:320 } }
                    Rectangle {
                        anchors.right: parent.right; anchors.rightMargin:-4; anchors.verticalCenter:parent.verticalCenter
                        width:9;height:9;radius:5;color:"#e2fffc";border.width:2;border.color:"#22c6b0"
                    }
                }
            }
        }

    }

    // GPS state pill (top-right).
    Rectangle {
        visible: page.testMode || !page.controller.positionValid || (!page.drivingFocus && !page.guiding)
        z: 3
        anchors.right: parent.right; anchors.rightMargin: 16
        anchors.top: parent.top; anchors.topMargin: page.compact ? 12 : 56
        width: gpsText.implicitWidth + 24; height: 28; radius: 14
        color: Theme.dark ? "#de0f1826" : "#e2142438"
        border.width: 1; border.color: "#4a85b2d6"
        Text {
            id: gpsText; anchors.centerIn: parent; font.pixelSize: 11; font.letterSpacing: 0.7
            color: page.testMode ? Theme.stateWarning : page.controller.positionValid ? Theme.accentGold : "#b5c8dc"
            text: page.testMode ? (mapLoader.item && mapLoader.item.gpsValid ? "TEST \u00b7 POSITION VALID" : "TEST \u00b7 NO POSITION")
                : page.controller.positionValid ? "GPS \u00b7 READY" : "GPS \u00b7 UNAVAILABLE"
        }
    }

    // Route overlay warning pill (bottom-right).
    Rectangle {
        visible: page.testMode || (page.guiding && !(mapLoader.item && mapLoader.item.liveRouteVisible))
        z: 3
        anchors.right: parent.right; anchors.rightMargin: 16
        anchors.bottom: parent.bottom
        anchors.bottomMargin: page.compact ? 12 : (page.drivingFocus ? 16 : 88)
        width: routeText.implicitWidth + 20; height: 26; radius: 10
        color: Theme.dark ? "#de0f1826" : "#e2142438"
        border.width: 1; border.color: "#4a85b2d6"
        Text {
            id: routeText; anchors.centerIn: parent
            text: page.testMode ? (mapLoader.item && mapLoader.item.testRouteVisible ? "TEST LINE \u00b7 not a real route" : "TEST \u00b7 no position")
                : (mapLoader.item && mapLoader.item.liveRouteVisible ? "Route on map" : page.controller.routeReady ? "Waiting for route geometry" : "No route displayed")
            font.pixelSize: 11; color: Theme.textPrimary
        }
    }

    // Keep the trip action separate from the map tools that fade after six seconds.
    Rectangle {
        id: endTripButton
        objectName: "endTripButton"
        anchors.left: turnCard.left
        anchors.top: turnCard.bottom
        anchors.topMargin: 12
        width: 156; height: 52; radius: 16; z: 4
        visible: page.remoteGuidance && (!page.compact || endWait.running || retry) && !page.searchOpen
        readonly property bool online: page.controller.backendConnected &&
            !!page.controller.destination.syncReady
        readonly property string tripKey: page.controller.routeId || ""
        property bool retry: false
        function resetEnd() { endWait.stop(); retry = false }
        onTripKeyChanged: resetEnd()
        onOnlineChanged: if (!online) resetEnd()
        Connections {
            target: page
            function onRemoteGuidanceChanged() { if (!page.remoteGuidance) endTripButton.resetEnd() }
        }
        Timer {
            id: endWait
            interval: 4500
            onTriggered: endTripButton.retry = page.remoteGuidance && endTripButton.online
        }
        color: !online || endWait.running ? "#ed253246" : endTouch.pressed ? "#861734" : "#b82440"
        border.color: online ? "#ff8996" : "#8293a6"
        Row {
            anchors.centerIn: parent
            spacing: 10
            Rectangle {
                width: 14; height: 14; radius: 3; color: "#ffffff"
                anchors.verticalCenter: parent.verticalCenter
                visible: endTripButton.online && !endWait.running
            }
            Text {
                text: !endTripButton.online ? "Check phone link" :
                      endWait.running ? "Ending…" : endTripButton.retry ? "Retry end" : "End route"
                color: "#ffffff"; font.pixelSize: endTripButton.online ? 17 : 15
                font.weight: Font.DemiBold
            }
        }
        MouseArea {
            id: endTouch
            anchors.fill: parent
            enabled: endTripButton.online && !endWait.running
            property string pressedTrip: ""
            onPressed: pressedTrip = endTripButton.tripKey
            onClicked: {
                if (!page.guiding || !endTripButton.online || endWait.running ||
                        pressedTrip !== endTripButton.tripKey) return
                endTripButton.retry = false
                endWait.start()
                page.controller.endGuidance()
                page.exitGuidance()
            }
        }
    }

    // Destination search + voice guidance pills (bottom-left, auto-hide after 6s).
    Row {
        opacity: page.drivingFocus ? 0 : 1
        Behavior on opacity { NumberAnimation { duration: 180 } }
        visible: opacity > 0
        enabled: !page.drivingFocus
        z: 3
        x: 16
        anchors.bottom: parent.bottom
        anchors.bottomMargin: (page.compact ? 0 : (page.drivingFocus ? 8 : 80)) + (mapLoader.item && mapLoader.item.missingTile ? 74 : 38)
        Behavior on anchors.bottomMargin { NumberAnimation { duration: 220; easing.type: Easing.OutCubic } }
        spacing: 10
        Rectangle {
            width: turnCard.small ? 48 : 118; height: 46; radius: 23
            color: searchTouch.pressed ? Theme.buttonPressed : (Theme.dark ? "#de0f1826" : "#e2142438")
            border.width: 1; border.color: "#4a85b2d6"
            Row {
                anchors.centerIn: parent; spacing: 8
                CockpitIcon { width: 20; height: 20; glow: 0; kind: "search"; ink: Theme.icon; anchors.verticalCenter: parent.verticalCenter }
                Text { visible: !turnCard.small; text: "Search"; color: Theme.textPrimary; font.pixelSize: 14; font.weight: Font.DemiBold; anchors.verticalCenter: parent.verticalCenter }
            }
            MouseArea { id: searchTouch; anchors.fill: parent; onClicked: page.searchOpen = true }
        }
        Rectangle {
            readonly property bool muted: Boolean(page.controller.destination.voiceMuted)
            width: turnCard.small ? 48 : 136; height: 46; radius: 23
            color: voiceTouch.pressed ? Theme.buttonPressed : (muted ? Theme.dangerFill : (Theme.dark ? "#de0f1826" : "#e2142438"))
            border.width: 1; border.color: muted ? Theme.stateError : "#4a85b2d6"
            Row {
                anchors.centerIn: parent; spacing: 8
                CockpitIcon {
                    width: 20; height: 20; glow: 0
                    kind: parent.parent.muted ? "mute" : "volume"
                    ink: parent.parent.muted ? Theme.stateError : Theme.accentGold
                    anchors.verticalCenter: parent.verticalCenter
                }
                Text {
                    visible: !turnCard.small
                    text: parent.parent.muted ? "Voice: OFF" : "Voice: ON"
                    color: Theme.textPrimary; font.pixelSize: 14; font.weight: Font.DemiBold
                    anchors.verticalCenter: parent.verticalCenter
                }
            }
            MouseArea { id: voiceTouch; anchors.fill: parent; onClicked: page.controller.setVoiceMuted(!parent.muted) }
        }

    }

    // Destination search keyboard (phone online search + offline local POI lookup).
    Rectangle {
        id: searchPanel
        anchors.fill: parent
        anchors.topMargin: page.compact ? 0 : 48
        anchors.bottomMargin: page.compact ? 0 : 80
        anchors.leftMargin: page.compact ? 0 : 12
        anchors.rightMargin: page.compact ? 0 : 12
        z: 20; visible: page.searchOpen; color: Theme.panelSolid; radius: Theme.radius
        MouseArea { anchors.fill: parent }
        property string query: ""
        property int selected: -1
        readonly property var info: page.controller.destination
        property bool offline: false
        property var matches: []
        readonly property var places: offline ? matches.map(function(r) { return r.label }) : (info.rows || [])

        function localSearch() {
            selected = -1
            let m = mapLoader.item
            let fix = m && m.liveGpsValid
            matches = cockpitCamera.cityFind(query, fix ? page.controller.latitude : 999, fix ? page.controller.longitude : 999)
        }
        onQueryChanged: if (offline) localSearch()
        onVisibleChanged: if (!visible) { offline = false; selected = -1 }
        onOfflineChanged: { selected = -1; if (offline) localSearch() }

        Connections {
            target: page.controller
            function onDestinationChanged() {
                if (searchPanel.offline) return
                searchPanel.selected = -1
                if (searchPanel.info.status === "Route started") page.searchOpen = false
            }
        }

        Column {
            anchors.fill: parent; anchors.margins: 10; spacing: 4
            Row {
                spacing: 6
                Text {
                    width: searchPanel.width - 332; height: 40; verticalAlignment: Text.AlignVCenter
                    text: searchPanel.query || "Enter place or hospital"
                    color: Theme.textPrimary; elide: Text.ElideRight; font.pixelSize: 20; textFormat: Text.PlainText
                }
                Repeater {
                    model: [searchPanel.offline ? "Phone" : "Offline", "Search", "Close"]
                    delegate: Rectangle {
                        required property string modelData
                        width: 92; height: 40; radius: 8; color: Theme.buttonFill
                        Text { anchors.centerIn: parent; color: Theme.textPrimary; text: modelData }
                        MouseArea {
                            anchors.fill: parent
                            enabled: modelData !== "Search" || (searchPanel.query.trim().length >= 2 &&
                                (searchPanel.offline || (searchPanel.info.available && !searchPanel.info.busy)))
                            onClicked: {
                                if (modelData === "Close") page.searchOpen = false
                                else if (modelData !== "Search") searchPanel.offline = !searchPanel.offline
                                else if (searchPanel.offline) searchPanel.localSearch()
                                else page.controller.destinationRequest(searchPanel.query, "", -1)
                            }
                        }
                    }
                }
            }
            Repeater {
                model: ["1234567890", "QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM \u232b"]
                delegate: Row {
                    required property string modelData
                    property string keys: modelData
                    spacing: 3
                    Repeater {
                        model: parent.keys.split("")
                        delegate: Rectangle {
                            required property string modelData
                            width: (searchPanel.width - 54) / 10; height: 34; color: Theme.card; radius: 5
                            Text { anchors.centerIn: parent; text: modelData === " " ? "Space" : modelData; color: Theme.textPrimary }
                            MouseArea {
                                anchors.fill: parent
                                onClicked: {
                                    if (modelData === "\u232b") searchPanel.query = searchPanel.query.slice(0, -1)
                                    else if (searchPanel.query.length < 48) searchPanel.query += modelData.toLowerCase()
                                }
                            }
                        }
                    }
                }
            }
            Text {
                color: Theme.textSecondary
                text: searchPanel.offline ?
                    (searchPanel.query.trim().length < 2 ? "Offline \u00b7 Type a place or category" :
                    searchPanel.matches.length ? "Offline \u00b7 Select a place \u00b7 Distances are straight-line" : "No match in local tiles") :
                    searchPanel.info.busy ? "Waiting for phone\u2026" : !searchPanel.info.available ? "Connect the updated navigation phone" : (searchPanel.info.status || "Search using your phone")
                textFormat: Text.PlainText
            }
            ListView {
                width: parent.width; height: Math.max(40, searchPanel.height - 284); clip: true; model: searchPanel.places
                delegate: Rectangle {
                    required property int index; required property string modelData
                    width: ListView.view.width; height: 42; color: searchPanel.selected === index ? Theme.selectedFill : Theme.card
                    Text { anchors.centerIn: parent; width: parent.width - 16; color: Theme.textPrimary; textFormat: Text.PlainText; text: modelData; elide: Text.ElideRight }
                    MouseArea { anchors.fill: parent; onClicked: searchPanel.selected = index }
                }
            }
            Rectangle {
                width: 150; height: 40; radius: 8
                enabled: searchPanel.selected >= 0 && (searchPanel.offline ?
                    (mapLoader.item !== null && searchPanel.selected < searchPanel.matches.length) :
                    (searchPanel.info.available && !searchPanel.info.busy))
                color: enabled ? Theme.answerFill : Theme.buttonDisabled
                Text { anchors.centerIn: parent; color: Theme.textPrimary; text: searchPanel.offline ? "Show on map" : "Start route" }
                MouseArea {
                    anchors.fill: parent
                    onClicked: {
                        if (searchPanel.offline) {
                            if (mapLoader.item.pinPlace(searchPanel.matches[searchPanel.selected])) page.searchOpen = false
                        } else page.controller.destinationRequest("", searchPanel.info.id, searchPanel.selected)
                    }
                }
            }
        }
    }

    MapFrame { anchors.fill: parent; z: 10; visible: page.compact }
}