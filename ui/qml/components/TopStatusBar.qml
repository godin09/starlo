import QtQuick

Rectangle {
    id: root
    width: Theme.screenWidth
    height: Theme.topBarHeight
    color: Theme.cardSurface
    border.color: Theme.cardBorder
    border.width: 1

    property alias headlights: telltaleHeadlights.active
    property alias lowFuel: telltaleLowFuel.active
    property alias batteryFault: telltaleBattery.active
    property alias idsSecure: telltaleIds.active
    property alias checkEngine: telltaleEngine.active
    property string driveMode: "COMFORT"
    property string clockTime: "10:45:00"
    property int ambientTemp: 23
    property bool bleConnected: true

    Row {
        id: leftTellTales
        anchors.left: parent.left
        anchors.leftMargin: 20
        anchors.verticalCenter: parent.verticalCenter
        spacing: 16

        TellTaleIcon {
            id: telltaleHeadlights
            iconType: "headlights"
            active: true
            activeColor: Theme.accentCyan
        }

        TellTaleIcon {
            id: telltaleLowFuel
            iconType: "low_fuel"
            active: false
            activeColor: Theme.alertAmber
        }

        TellTaleIcon {
            id: telltaleBattery
            iconType: "battery"
            active: false
            activeColor: Theme.alertRed
        }

        TellTaleIcon {
            id: telltaleEngine
            iconType: "check_engine"
            active: false
            activeColor: Theme.alertAmber
        }

        TellTaleIcon {
            id: telltaleIds
            iconType: "ids"
            active: true
            activeColor: Theme.accentEmerald
        }
    }

    // Center Drive Mode Indicator
    Rectangle {
        id: driveModeBadge
        anchors.centerIn: parent
        width: 110
        height: 28
        radius: 14
        color: root.driveMode === "SPORT" ? "#31180A" : (root.driveMode === "ECO" ? "#062A1F" : "#141C28")
        border.color: root.driveMode === "SPORT" ? Theme.accentAmber : (root.driveMode === "ECO" ? Theme.accentEmerald : Theme.cardBorderActive)
        border.width: 1

        Row {
            anchors.centerIn: parent
            spacing: 6

            Rectangle {
                width: 6
                height: 6
                radius: 3
                anchors.verticalCenter: parent.verticalCenter
                color: root.driveMode === "SPORT" ? Theme.accentAmber : (root.driveMode === "ECO" ? Theme.accentEmerald : Theme.accentCyan)
            }

            Text {
                text: root.driveMode
                color: Theme.textPrimary
                font.family: Theme.fontDisplay
                font.pixelSize: 11
                font.bold: true
                font.letterSpacing: 1.5
                anchors.verticalCenter: parent.verticalCenter
            }
        }
    }

    // Right Status Telemetry (BLE + Temp + Clock)
    Row {
        id: rightStatus
        anchors.right: parent.right
        anchors.rightMargin: 20
        anchors.verticalCenter: parent.verticalCenter
        spacing: 18

        // BLE GATT Status Indicator
        Row {
            anchors.verticalCenter: parent.verticalCenter
            spacing: 5

            Rectangle {
                width: 7
                height: 7
                radius: 3.5
                anchors.verticalCenter: parent.verticalCenter
                color: root.bleConnected ? Theme.accentCyan : Theme.textMuted
            }

            Text {
                text: "BLE"
                color: root.bleConnected ? Theme.textPrimary : Theme.textMuted
                font.family: Theme.fontDisplay
                font.pixelSize: 11
                font.bold: true
                anchors.verticalCenter: parent.verticalCenter
            }
        }

        // Ambient Temperature
        Text {
            text: root.ambientTemp + "°C"
            color: Theme.textSecondary
            font.family: Theme.fontNumeric
            font.pixelSize: 13
            anchors.verticalCenter: parent.verticalCenter
        }

        // Live Digital Clock
        Text {
            text: root.clockTime
            color: Theme.textPrimary
            font.family: Theme.fontNumeric
            font.pixelSize: 14
            font.bold: true
            anchors.verticalCenter: parent.verticalCenter
        }
    }
}
