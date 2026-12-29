import QtQuick

Rectangle {
    id: root
    width: Theme.screenWidth
    height: Theme.bottomDockHeight
    color: Theme.cardSurface
    border.color: Theme.cardBorder
    border.width: 1

    property int activeIndex: 0
    signal viewSelected(int index)

    Row {
        anchors.centerIn: parent
        spacing: 24

        // Fitts's Law Touch Target 1: Instrument Cluster
        Rectangle {
            width: 140
            height: 50
            radius: 8
            color: root.activeIndex === 0 ? "#1C2433" : "transparent"
            border.color: root.activeIndex === 0 ? Theme.accentCyan : "transparent"
            border.width: 1

            Row {
                anchors.centerIn: parent
                spacing: 10

                Text {
                    text: "◉"
                    color: root.activeIndex === 0 ? Theme.accentCyan : Theme.textSecondary
                    font.family: Theme.fontDisplay
                    font.pixelSize: 18
                    anchors.verticalCenter: parent.verticalCenter
                }

                Text {
                    text: "CLUSTER"
                    color: root.activeIndex === 0 ? Theme.accentCyan : Theme.textSecondary
                    font.family: Theme.fontDisplay
                    font.pixelSize: 12
                    font.bold: true
                    font.letterSpacing: 1.0
                    anchors.verticalCenter: parent.verticalCenter
                }
            }

            MouseArea {
                anchors.fill: parent
                onClicked: {
                    root.activeIndex = 0;
                    root.viewSelected(0);
                }
            }
        }

        // Fitts's Law Touch Target 2: Diagnostics & Telemetry
        Rectangle {
            width: 155
            height: 50
            radius: 8
            color: root.activeIndex === 1 ? "#1C2433" : "transparent"
            border.color: root.activeIndex === 1 ? Theme.accentAmber : "transparent"
            border.width: 1

            Row {
                anchors.centerIn: parent
                spacing: 10

                Text {
                    text: "◈"
                    color: root.activeIndex === 1 ? Theme.accentAmber : Theme.textSecondary
                    font.family: Theme.fontDisplay
                    font.pixelSize: 18
                    anchors.verticalCenter: parent.verticalCenter
                }

                Text {
                    text: "DIAGNOSTICS"
                    color: root.activeIndex === 1 ? Theme.accentAmber : Theme.textSecondary
                    font.family: Theme.fontDisplay
                    font.pixelSize: 12
                    font.bold: true
                    font.letterSpacing: 1.0
                    anchors.verticalCenter: parent.verticalCenter
                }
            }

            MouseArea {
                anchors.fill: parent
                onClicked: {
                    root.activeIndex = 1;
                    root.viewSelected(1);
                }
            }
        }

        // Fitts's Law Touch Target 3: Drive Mode Quick Toggle
        Rectangle {
            width: 130
            height: 50
            radius: 8
            color: "transparent"
            border.color: Theme.cardBorder
            border.width: 1

            Row {
                anchors.centerIn: parent
                spacing: 8

                Text {
                    text: "⚡"
                    color: Theme.accentAmber
                    font.family: Theme.fontDisplay
                    font.pixelSize: 16
                    anchors.verticalCenter: parent.verticalCenter
                }

                Text {
                    text: "DRIVE MODE"
                    color: Theme.textSecondary
                    font.family: Theme.fontDisplay
                    font.pixelSize: 11
                    font.bold: true
                    anchors.verticalCenter: parent.verticalCenter
                }
            }

            MouseArea {
                anchors.fill: parent
                onClicked: {
                    root.viewSelected(2); // trigger drive mode toggle
                }
            }
        }
    }
}
