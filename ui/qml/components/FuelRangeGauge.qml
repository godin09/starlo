import QtQuick

Rectangle {
    id: root
    width: parent ? parent.width : 290
    height: 120
    radius: 12
    color: Theme.cardSurface
    border.color: Theme.cardBorder
    border.width: 1

    property real fuelPercent: 65.0
    property bool sensorValid: false
    property int rangeKm: -1

    Column {
        anchors.fill: parent
        anchors.margins: 16
        spacing: 12

        // Header + Range Numeric
        Item {
            width: parent.width
            height: 24

            Text {
                anchors.left: parent.left
                anchors.verticalCenter: parent.verticalCenter
                text: "RANGE"
                color: Theme.textSecondary
                font.family: Theme.fontDisplay
                font.pixelSize: 10
                font.bold: true
                font.letterSpacing: 1.2
            }

            Text {
                anchors.right: parent.right
                anchors.verticalCenter: parent.verticalCenter
                text: root.sensorValid && root.rangeKm >= 0 ? root.rangeKm + " km" : "-- km"
                color: !root.sensorValid ? Theme.textSecondary : root.fuelPercent < 15.0 ? Theme.alertRed : Theme.accentCyan
                font.family: Theme.fontNumeric
                font.pixelSize: 18
                font.bold: true
            }
        }

        // Horizontal Fuel Bar Container
        Rectangle {
            width: parent.width
            height: 14
            radius: 7
            color: "#0A0D14"
            border.color: "#1A2230"
            border.width: 1

            // Active Fuel Bar with cyan-to-white gradient
            Rectangle {
                width: Math.max(14, (parent.width * (Math.min(100.0, Math.max(0.0, root.fuelPercent)) / 100.0)))
                visible: root.sensorValid
                height: parent.height
                radius: 7
                gradient: Gradient {
                    orientation: Gradient.Horizontal
                    GradientStop { position: 0.0; color: !root.sensorValid ? Theme.textSecondary : root.fuelPercent < 15.0 ? Theme.alertRed : Theme.accentCyan }
                    GradientStop { position: 1.0; color: !root.sensorValid ? Theme.textSecondary : root.fuelPercent < 15.0 ? "#FF8888" : "#E0F7FA" }
                }

                Behavior on width {
                    NumberAnimation { duration: 150; easing.type: Easing.OutQuad }
                }
            }
        }

        // Subtext: Fuel Level % and Status
        Item {
            width: parent.width
            height: 18

            Text {
                anchors.left: parent.left
                anchors.verticalCenter: parent.verticalCenter
                text: root.sensorValid ? "FUEL LEVEL: " + Math.round(root.fuelPercent) + "%" : "FUEL LEVEL: --"
                color: !root.sensorValid ? Theme.textSecondary : root.fuelPercent < 15.0 ? Theme.alertRed : Theme.textPrimary
                font.family: Theme.fontNumeric
                font.pixelSize: 12
                font.bold: true
            }

            Text {
                anchors.right: parent.right
                anchors.verticalCenter: parent.verticalCenter
                text: !root.sensorValid ? "UNAVAILABLE" : (root.fuelPercent < 15.0 ? "LOW FUEL" : "NOMINAL")
                color: !root.sensorValid ? Theme.textSecondary : root.fuelPercent < 15.0 ? Theme.alertRed : Theme.accentEmerald
                font.family: Theme.fontDisplay
                font.pixelSize: 10
                font.bold: true
                font.letterSpacing: 1.0
            }
        }
    }
}
