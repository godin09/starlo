import QtQuick
import QtQuick.Layouts

// Climate page. Opened from the TEMP tile on Home and from the Temperature card on Sensors.
// Layout follows a car climate panel: function strip on top, driver / cabin / passenger
// in the middle, vent mode row at the bottom.
// Settings here are local UI state for now. Only the cabin temperature comes from the
// controller (sensor); the Pi side does not receive climate commands yet.
Rectangle {
    id: root
    required property var controller
    color: Theme.panel; radius: Theme.radius; border.width: 1; border.color: Theme.panelBorder

    // ---- Live cabin sensor ---------------------------------------------
    readonly property real cabinTemp: controller.temperature == null ? NaN : Number(controller.temperature)
    readonly property bool cabinOk: isFinite(cabinTemp)

    // ---- User climate state --------------------------------------------
    property real leftTemp: 21.0       // driver target, 16 = LO, 30 = HI
    property real rightTemp: 21.0      // passenger target
    property bool syncEnabled: true    // passenger follows driver
    property bool acOn: true
    property bool acMax: false
    property bool autoMode: true
    property bool recircOn: false
    property bool powerOn: true
    property int fanLevel: 3           // 0..7
    property string ventMode: "face"   // "face", "feet", "faceFeet", "defrost"
    property int leftHeat: 0           // seat heating 0..3
    property int rightHeat: 0

    readonly property color hot: Theme.stateError
    readonly property color cold: Theme.accentSky
    readonly property real tempMin: 16.0
    readonly property real tempMax: 30.0

    // ---- Auto fan (cabin sensor vs. target) -----------------------------
    function updateAutoFan() {
        if (!powerOn) { fanLevel = 0; return }
        if (acMax)    { fanLevel = 7; return }
        if (!autoMode || !cabinOk) return
        var diff = cabinTemp - (leftTemp + rightTemp) / 2.0
        if (diff >= 6.0)      fanLevel = 7
        else if (diff >= 4.0) fanLevel = 6
        else if (diff >= 2.5) fanLevel = 5
        else if (diff >= 1.5) fanLevel = 4
        else if (diff >= 0.5) fanLevel = 3
        else if (diff >= 0.0) fanLevel = 2
        else                  fanLevel = 1
    }
    // Any control turns the system back on.
    function wake() { if (!powerOn) powerOn = true }

    Component.onCompleted: updateAutoFan()
    onCabinTempChanged: updateAutoFan()
    onLeftTempChanged: { if (syncEnabled) rightTemp = leftTemp; updateAutoFan() }
    onRightTempChanged: updateAutoFan()
    onAutoModeChanged: updateAutoFan()
    onAcMaxChanged: { if (acMax) acOn = true; updateAutoFan() }
    onPowerOnChanged: {
        if (powerOn && !autoMode && !acMax && fanLevel === 0) fanLevel = 1
        updateAutoFan()
    }

    // ---- Building blocks -----------------------------------------------
    // Function button (top strip, vent row)
    component Chip: Rectangle {
        id: chip
        property string label
        property string glyph: ""
        property bool active: false
        property bool dim: false
        signal clicked()
        radius: Theme.radiusSmall
        color: chipTouch.pressed ? Theme.buttonPressed : (active ? Theme.tabSelected : "transparent")
        border.width: 1
        border.color: active ? Theme.tabSelectedBorder : Theme.overlayBorder
        opacity: dim ? 0.45 : 1
        Row {
            anchors.centerIn: parent; spacing: 8
            ClimateGlyph {
                visible: chip.glyph !== ""
                anchors.verticalCenter: parent.verticalCenter
                width: 22; height: 22; kind: chip.glyph
                ink: chip.active ? Theme.accentGold : Theme.icon
            }
            Text {
                anchors.verticalCenter: parent.verticalCenter
                text: chip.label
                font.pixelSize: 15; font.weight: Font.DemiBold; font.letterSpacing: 1
                color: chip.active ? Theme.accentGold : Theme.textPrimary
            }
        }
        MouseArea { id: chipTouch; anchors.fill: parent; onClicked: chip.clicked() }
    }

    // Round - / + button
    component RoundBtn: Rectangle {
        id: rb
        property string text
        signal clicked()
        width: 52; height: 52; radius: 26
        color: rbTouch.pressed ? Theme.buttonPressed : Theme.buttonFill
        border.width: 1; border.color: Theme.overlayBorder
        Text { anchors.centerIn: parent; anchors.verticalCenterOffset: -2; text: rb.text; font.pixelSize: 30; color: Theme.textPrimary }
        MouseArea { id: rbTouch; anchors.fill: parent; onClicked: rb.clicked() }
    }

    // Red up / blue down arrow. Hold to keep stepping.
    component Stepper: Item {
        id: st
        property bool up: true
        property color ink
        signal step()
        width: 110; height: 54
        Rectangle {
            anchors.fill: parent; radius: Theme.radiusSmall
            color: stTouch.pressed ? Theme.buttonPressed : "transparent"
        }
        ClimateGlyph {
            anchors.centerIn: parent; width: 38; height: 38
            kind: st.up ? "chevronUp" : "chevronDown"; ink: st.ink
        }
        MouseArea {
            id: stTouch; anchors.fill: parent
            onPressed: { st.step(); holdDelay.restart() }
            onReleased: { holdDelay.stop(); repeat.stop() }
            onCanceled: { holdDelay.stop(); repeat.stop() }
        }
        Timer { id: holdDelay; interval: 420; onTriggered: repeat.start() }
        Timer { id: repeat; interval: 140; repeat: true; onTriggered: st.step() }
    }

    // Temperature column: arrow, big number, arrow, seat heat
    component TempBlock: Item {
        id: tb
        property real value: 21
        property bool live: true
        property string caption
        property int heat: 0
        signal up()
        signal down()
        signal heatTap()
        Column {
            anchors.centerIn: parent
            spacing: 4
            Stepper { anchors.horizontalCenter: parent.horizontalCenter; up: true; ink: root.hot; onStep: tb.up() }
            Text {
                anchors.horizontalCenter: parent.horizontalCenter
                text: !tb.live ? "OFF" : tb.value <= root.tempMin ? "LO" : tb.value >= root.tempMax ? "HI" : tb.value.toFixed(1) + "°"
                font.pixelSize: 62; font.weight: Font.DemiBold
                color: tb.live ? Theme.textPrimary : Theme.textMuted
            }
            Stepper { anchors.horizontalCenter: parent.horizontalCenter; up: false; ink: root.cold; onStep: tb.down() }
            Text {
                anchors.horizontalCenter: parent.horizontalCenter
                topPadding: 8
                text: tb.caption
                font.pixelSize: 12; font.letterSpacing: Theme.captionSpacing; color: Theme.label
            }
            // Seat heating: tap cycles off / 1 / 2 / 3
            Rectangle {
                anchors.horizontalCenter: parent.horizontalCenter
                width: 96; height: 46; radius: Theme.radiusSmall
                color: heatTouch.pressed ? Theme.buttonPressed : (tb.heat > 0 ? Theme.tabSelected : "transparent")
                border.width: 1; border.color: tb.heat > 0 ? Theme.tabSelectedBorder : Theme.overlayBorder
                Row {
                    anchors.centerIn: parent; spacing: 8
                    ClimateGlyph {
                        anchors.verticalCenter: parent.verticalCenter
                        width: 24; height: 24; kind: "seatHeat"
                        ink: tb.heat > 0 ? Theme.accentGold : Theme.icon
                    }
                    Row {
                        anchors.verticalCenter: parent.verticalCenter; spacing: 3
                        Repeater {
                            model: 3
                            Rectangle {
                                width: 6; height: 6; radius: 3
                                color: index < tb.heat ? Theme.accentGold : Theme.track
                            }
                        }
                    }
                }
                MouseArea { id: heatTouch; anchors.fill: parent; onClicked: tb.heatTap() }
            }
        }
    }

    // ---- Page layout ------------------------------------------------------
    // Fixed anchors (not a ColumnLayout) so the strips never stretch on a 1024 x 600 screen.
    Item {
        anchors.fill: parent
        anchors.margins: 18

        // Function strip
        RowLayout {
            id: topStrip
            anchors.top: parent.top; anchors.left: parent.left; anchors.right: parent.right
            height: 48
            spacing: 10
            Chip {
                Layout.fillWidth: true; Layout.fillHeight: true
                label: "AUTO"; active: root.powerOn && root.autoMode; dim: !root.powerOn
                onClicked: { root.wake(); root.autoMode = !root.autoMode; if (root.autoMode) root.acMax = false }
            }
            Chip {
                Layout.fillWidth: true; Layout.fillHeight: true
                label: "MAX A/C"; active: root.powerOn && root.acMax; dim: !root.powerOn
                onClicked: { root.wake(); root.acMax = !root.acMax; if (root.acMax) root.autoMode = false }
            }
            Chip {
                Layout.fillWidth: true; Layout.fillHeight: true
                label: "A/C"; active: root.powerOn && root.acOn; dim: !root.powerOn
                onClicked: { root.wake(); root.acOn = !root.acOn }
            }
            Chip {
                Layout.fillWidth: true; Layout.fillHeight: true
                label: "RECIRC"; glyph: "recirc"; active: root.powerOn && root.recircOn; dim: !root.powerOn
                onClicked: { root.wake(); root.recircOn = !root.recircOn }
            }
            Chip {
                Layout.fillWidth: true; Layout.fillHeight: true
                label: "SYNC"; active: root.powerOn && root.syncEnabled; dim: !root.powerOn
                onClicked: {
                    root.wake()
                    root.syncEnabled = !root.syncEnabled
                    if (root.syncEnabled) root.rightTemp = root.leftTemp
                }
            }
            Chip {
                Layout.preferredWidth: 96; Layout.fillHeight: true
                label: root.powerOn ? "OFF" : "ON"; active: !root.powerOn
                onClicked: root.powerOn = !root.powerOn
            }
        }

        // Vent mode strip
        RowLayout {
            id: ventStrip
            anchors.bottom: parent.bottom; anchors.left: parent.left; anchors.right: parent.right
            height: 48
            spacing: 10
            Chip {
                Layout.fillWidth: true; Layout.fillHeight: true
                label: "FACE"; glyph: "ventFace"; active: root.powerOn && root.ventMode === "face"; dim: !root.powerOn
                onClicked: { root.wake(); root.ventMode = "face" }
            }
            Chip {
                Layout.fillWidth: true; Layout.fillHeight: true
                label: "FACE + FEET"; glyph: "ventBoth"; active: root.powerOn && root.ventMode === "faceFeet"; dim: !root.powerOn
                onClicked: { root.wake(); root.ventMode = "faceFeet" }
            }
            Item { Layout.preferredWidth: 130; Layout.fillHeight: true }   // room for the Nova bot above the tab bar
            Chip {
                Layout.fillWidth: true; Layout.fillHeight: true
                label: "FEET"; glyph: "ventFeet"; active: root.powerOn && root.ventMode === "feet"; dim: !root.powerOn
                onClicked: { root.wake(); root.ventMode = "feet" }
            }
            Chip {
                Layout.fillWidth: true; Layout.fillHeight: true
                label: "DEFROST"; glyph: "defrost"; active: root.powerOn && root.ventMode === "defrost"; dim: !root.powerOn
                onClicked: { root.wake(); root.ventMode = "defrost"; root.acOn = true }
            }
        }

        // Driver | cabin | passenger
        Item {
            id: mid
            anchors.top: topStrip.bottom; anchors.topMargin: 10
            anchors.bottom: ventStrip.top; anchors.bottomMargin: 10
            anchors.left: parent.left; anchors.right: parent.right

            TempBlock {
                id: driverBlock
                anchors.right: parent.right; anchors.top: parent.top; anchors.bottom: parent.bottom
                width: 230
                caption: "DRIVER"; value: root.leftTemp; live: root.powerOn; heat: root.leftHeat
                onUp: { root.wake(); root.leftTemp = Math.min(root.tempMax, root.leftTemp + 0.5) }
                onDown: { root.wake(); root.leftTemp = Math.max(root.tempMin, root.leftTemp - 0.5) }
                onHeatTap: { root.wake(); root.leftHeat = (root.leftHeat + 1) % 4 }
            }
            TempBlock {
                id: passengerBlock
                anchors.left: parent.left; anchors.top: parent.top; anchors.bottom: parent.bottom
                width: 230
                caption: "PASSENGER"; value: root.rightTemp; live: root.powerOn; heat: root.rightHeat
                onUp: { root.wake(); root.syncEnabled = false; root.rightTemp = Math.min(root.tempMax, root.rightTemp + 0.5) }
                onDown: { root.wake(); root.syncEnabled = false; root.rightTemp = Math.max(root.tempMin, root.rightTemp - 0.5) }
                onHeatTap: { root.wake(); root.rightHeat = (root.rightHeat + 1) % 4 }
            }

            Item {
                id: center
                anchors.left: passengerBlock.right; anchors.right: driverBlock.left
                anchors.top: parent.top; anchors.bottom: parent.bottom

                // Cabin sensor + mode
                Row {
                    id: statusRow
                    anchors.top: parent.top; anchors.horizontalCenter: parent.horizontalCenter
                    spacing: 14
                    Text {
                        text: "CABIN  " + (root.cabinOk ? root.cabinTemp.toFixed(1) + " °C" : "--")
                        font.pixelSize: 15; font.letterSpacing: 1.2; color: Theme.textSecondary
                    }
                    Text {
                        text: !root.powerOn ? "STANDBY"
                              : root.acMax ? "MAX COOLING"
                              : root.autoMode ? "AUTO" : "MANUAL"
                        font.pixelSize: 15; font.weight: Font.DemiBold; font.letterSpacing: 1.2
                        color: !root.powerOn ? Theme.textMuted : Theme.accentGold
                    }
                }

                // Fan speed
                Row {
                    id: fanRow
                    anchors.bottom: parent.bottom; anchors.horizontalCenter: parent.horizontalCenter
                    spacing: 18
                    RoundBtn {
                        anchors.verticalCenter: parent.verticalCenter
                        text: "−"
                        onClicked: {
                            root.wake(); root.autoMode = false; root.acMax = false
                            root.fanLevel = Math.max(1, root.fanLevel - 1)
                        }
                    }
                    Column {
                        spacing: 2
                        Row {
                            anchors.horizontalCenter: parent.horizontalCenter
                            spacing: 8
                            ClimateGlyph {
                                anchors.verticalCenter: parent.verticalCenter
                                width: 26; height: 26; kind: "fan"
                                ink: root.powerOn ? Theme.accentSky : Theme.textMuted
                            }
                            Text {
                                anchors.verticalCenter: parent.verticalCenter
                                text: root.powerOn ? root.fanLevel : "–"
                                font.pixelSize: 30; font.weight: Font.DemiBold
                                color: root.powerOn ? Theme.textPrimary : Theme.textMuted
                            }
                        }
                        Row {
                            spacing: 6
                            Repeater {
                                model: 7
                                Item {
                                    width: 32; height: 26
                                    Rectangle {
                                        anchors.verticalCenter: parent.verticalCenter
                                        width: parent.width; height: 8; radius: 4
                                        color: index < root.fanLevel
                                               ? Theme.accentSky
                                               : Theme.track
                                    }
                                    MouseArea {
                                        anchors.fill: parent
                                        onClicked: {
                                            root.wake(); root.autoMode = false; root.acMax = false
                                            root.fanLevel = index + 1
                                        }
                                    }
                                }
                            }
                        }
                    }
                    RoundBtn {
                        anchors.verticalCenter: parent.verticalCenter
                        text: "+"
                        onClicked: {
                            root.wake(); root.autoMode = false; root.acMax = false
                            root.fanLevel = Math.min(7, root.fanLevel + 1)
                        }
                    }
                }

                // Two seats with airflow, between the status line and the fan row
                Item {
                    id: seatArea
                    anchors.top: statusRow.bottom; anchors.topMargin: 6
                    anchors.bottom: fanRow.top; anchors.bottomMargin: 6
                    anchors.left: parent.left; anchors.right: parent.right
                    readonly property real seatH: Math.min(height, 240)
                    ClimateSeat {
                        anchors.verticalCenter: parent.verticalCenter
                        anchors.right: parent.horizontalCenter; anchors.rightMargin: 36
                        height: seatArea.seatH; width: height * 150 / 190
                        on: root.powerOn; fan: root.fanLevel; heat: root.rightHeat
                        face: root.ventMode === "face" || root.ventMode === "faceFeet"
                        feet: root.ventMode === "feet" || root.ventMode === "faceFeet"
                        defrost: root.ventMode === "defrost"
                    }
                    ClimateSeat {
                        mirror: true
                        anchors.verticalCenter: parent.verticalCenter
                        anchors.left: parent.horizontalCenter; anchors.leftMargin: 36
                        height: seatArea.seatH; width: height * 150 / 190
                        on: root.powerOn; fan: root.fanLevel; heat: root.leftHeat
                        face: root.ventMode === "face" || root.ventMode === "faceFeet"
                        feet: root.ventMode === "feet" || root.ventMode === "faceFeet"
                        defrost: root.ventMode === "defrost"
                    }
                }
            }
        }
    }
}
