import QtQuick

Item {
    id: root
    width: Theme.screenWidth
    height: 44
    visible: opacity > 0.01
    opacity: active ? 1.0 : 0.0

    property bool active: false
    property string alertMessage: "CRITICAL FAULT DETECTED"

    // High performance <50ms takeover animation
    Behavior on opacity {
        NumberAnimation { duration: 40; easing.type: Easing.OutQuad }
    }

    Rectangle {
        anchors.fill: parent
        color: Theme.alertRed

        // Subtle flashing pulse animation
        SequentialAnimation on opacity {
            running: root.active
            loops: Animation.Infinite
            NumberAnimation { to: 0.88; duration: 250 }
            NumberAnimation { to: 1.0; duration: 250 }
        }

        Row {
            anchors.centerIn: parent
            spacing: 14

            Text {
                text: "⚠"
                color: "#FFFFFF"
                font.family: Theme.fontDisplay
                font.pixelSize: 18
                anchors.verticalCenter: parent.verticalCenter
            }

            Text {
                text: root.alertMessage
                color: "#FFFFFF"
                font.family: Theme.fontDisplay
                font.pixelSize: 13
                font.bold: true
                font.letterSpacing: 1.2
                anchors.verticalCenter: parent.verticalCenter
            }

            Text {
                text: "⚠"
                color: "#FFFFFF"
                font.family: Theme.fontDisplay
                font.pixelSize: 18
                anchors.verticalCenter: parent.verticalCenter
            }
        }
    }

    Rectangle {
        width: parent.width
        height: 1
        anchors.bottom: parent.bottom
        color: "#FFAAA8"
    }
}
