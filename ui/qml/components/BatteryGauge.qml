import QtQuick

Rectangle {
    id: root
    width: parent ? parent.width : 290
    height: 120
    radius: 12
    color: Theme.cardSurface
    border.color: Theme.cardBorder
    border.width: 1

    property real batteryVoltage: 12.60
    property bool sensorValid: false

    Column {
        anchors.fill: parent
        anchors.margins: 16
        spacing: 12

        // Header + Voltage
        Item {
            width: parent.width
            height: 24

            Text {
                anchors.left: parent.left
                anchors.verticalCenter: parent.verticalCenter
                text: "BATTERY"
                color: Theme.textSecondary
                font.family: Theme.fontDisplay
                font.pixelSize: 10
                font.bold: true
                font.letterSpacing: 1.2
            }

            Text {
                anchors.right: parent.right
                anchors.verticalCenter: parent.verticalCenter
                text: root.sensorValid ? root.batteryVoltage.toFixed(2) + " V" : "-- V"
                color: !root.sensorValid ? Theme.textSecondary : root.batteryVoltage < 11.5 ? Theme.alertRed : Theme.textPrimary
                font.family: Theme.fontNumeric
                font.pixelSize: 18
                font.bold: true
            }
        }

        // Horizontal Battery Health Bar
        Rectangle {
            width: parent.width
            height: 14
            radius: 7
            color: "#0A0D14"
            border.color: "#1A2230"
            border.width: 1

            // Scale 10V (0%) to 15V (100%)
            property real ratio: Math.max(0.0, Math.min(1.0, (root.batteryVoltage - 10.0) / 5.0))

            Rectangle {
                width: Math.max(14, parent.width * parent.ratio)
                visible: root.sensorValid
                height: parent.height
                radius: 7
                color: !root.sensorValid ? Theme.textSecondary : root.batteryVoltage < 11.5 ? Theme.alertRed : (root.batteryVoltage > 13.5 ? Theme.accentCyan : Theme.accentEmerald)

                Behavior on width {
                    NumberAnimation { duration: 150; easing.type: Easing.OutQuad }
                }
            }
        }

        // Status Subtext
        Row {
            width: parent.width
            spacing: 8

            Text {
                text: !root.sensorValid ? "SENSOR UNAVAILABLE" : (root.batteryVoltage < 11.5 ? "LOW BENCH VOLTAGE" : "BENCH VOLTAGE")
                color: !root.sensorValid ? Theme.textSecondary : root.batteryVoltage < 11.5 ? Theme.alertRed : (root.batteryVoltage > 13.5 ? Theme.accentCyan : Theme.accentEmerald)
                font.family: Theme.fontDisplay
                font.pixelSize: 10
                font.bold: true
                font.letterSpacing: 0.8
            }
        }
    }
}
