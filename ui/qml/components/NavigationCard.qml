import QtQuick

Rectangle {
    id: root
    width: parent ? parent.width : 290
    height: 180
    radius: 12
    color: Theme.cardSurface
    border.color: Theme.cardBorder
    border.width: 1

    property bool navigationActive: false
    property string statusText: "PHONE DISCONNECTED"
    property string maneuver: ""
    property string distance: ""
    property string street: ""
    property string eta: ""
    property string remaining: ""

    onManeuverChanged: maneuverCanvas.requestPaint()
    onNavigationActiveChanged: maneuverCanvas.requestPaint()

    Column {
        anchors.fill: parent
        anchors.margins: 16
        spacing: 8

        // Top Header
        Row {
            width: parent.width
            spacing: 8

            Rectangle {
                width: 6
                height: 6
                radius: 3
                anchors.verticalCenter: parent.verticalCenter
                color: root.navigationActive ? Theme.accentCyan : Theme.textSecondary
            }

            Text {
                text: "NAVIGATION  •  BLE TBT"
                color: Theme.textSecondary
                font.family: Theme.fontDisplay
                font.pixelSize: 10
                font.bold: true
                font.letterSpacing: 1.2
            }
        }

        // Maneuver Icon + Distance
        Row {
            spacing: 18
            anchors.horizontalCenter: parent.horizontalCenter

            // Maneuver Vector Icon
            Canvas {
                id: maneuverCanvas
                width: 48
                height: 48
                anchors.verticalCenter: parent.verticalCenter
                renderTarget: Canvas.FramebufferObject

                onPaint: {
                    var ctx = getContext("2d");
                    ctx.reset();
                    ctx.clearRect(0, 0, width, height);
                    if (!root.navigationActive || root.maneuver === "")
                        return;

                    ctx.lineWidth = 4;
                    ctx.lineCap = "round";
                    ctx.lineJoin = "round";
                    ctx.strokeStyle = Theme.accentCyan;

                    var w = width;
                    var h = height;

                    if (root.maneuver === "left") {
                        ctx.beginPath();
                        ctx.moveTo(w * 0.75, h * 0.85);
                        ctx.lineTo(w * 0.75, h * 0.50);
                        ctx.quadraticCurveTo(w * 0.75, h * 0.30, w * 0.50, h * 0.30);
                        ctx.lineTo(w * 0.25, h * 0.30);
                        ctx.stroke();

                        // Arrow head
                        ctx.beginPath();
                        ctx.moveTo(w * 0.40, h * 0.15);
                        ctx.lineTo(w * 0.22, h * 0.30);
                        ctx.lineTo(w * 0.40, h * 0.45);
                        ctx.stroke();
                    } else if (root.maneuver === "right") {
                        ctx.beginPath();
                        ctx.moveTo(w * 0.25, h * 0.85);
                        ctx.lineTo(w * 0.25, h * 0.50);
                        ctx.quadraticCurveTo(w * 0.25, h * 0.30, w * 0.50, h * 0.30);
                        ctx.lineTo(w * 0.75, h * 0.30);
                        ctx.stroke();

                        // Arrow head
                        ctx.beginPath();
                        ctx.moveTo(w * 0.60, h * 0.15);
                        ctx.lineTo(w * 0.78, h * 0.30);
                        ctx.lineTo(w * 0.60, h * 0.45);
                        ctx.stroke();
                    } else if (root.maneuver === "uturn") {
                        ctx.beginPath();
                        ctx.moveTo(w * 0.65, h * 0.85);
                        ctx.lineTo(w * 0.65, h * 0.45);
                        ctx.arc(w * 0.45, h * 0.45, w * 0.20, 0, Math.PI, true);
                        ctx.lineTo(w * 0.25, h * 0.75);
                        ctx.stroke();

                        // Arrow head
                        ctx.beginPath();
                        ctx.moveTo(w * 0.12, h * 0.62);
                        ctx.lineTo(w * 0.25, h * 0.78);
                        ctx.lineTo(w * 0.38, h * 0.62);
                        ctx.stroke();
                    } else if (root.maneuver === "roundabout") {
                        ctx.beginPath();
                        ctx.arc(w * 0.5, h * 0.5, w * 0.28, -Math.PI * 0.6, Math.PI * 0.8, false);
                        ctx.stroke();

                        // Arrow head
                        ctx.beginPath();
                        ctx.moveTo(w * 0.75, h * 0.25);
                        ctx.lineTo(w * 0.75, h * 0.08);
                        ctx.lineTo(w * 0.58, h * 0.22);
                        ctx.stroke();
                    } else if (root.maneuver === "straight") {
                        ctx.beginPath();
                        ctx.moveTo(w * 0.5, h * 0.85);
                        ctx.lineTo(w * 0.5, h * 0.20);
                        ctx.stroke();

                        // Arrow head
                        ctx.beginPath();
                        ctx.moveTo(w * 0.32, h * 0.38);
                        ctx.lineTo(w * 0.50, h * 0.18);
                        ctx.lineTo(w * 0.68, h * 0.38);
                        ctx.stroke();
                    }
                }
            }

            // Distance Text
            Column {
                anchors.verticalCenter: parent.verticalCenter
                spacing: 2

                Text {
                    text: root.navigationActive && root.distance !== "" ? root.distance : "--"
                    color: Theme.textPrimary
                    font.family: Theme.fontNumeric
                    font.pixelSize: 28
                    font.bold: true
                }

                Text {
                    text: !root.navigationActive ? "UNAVAILABLE" :
                          root.maneuver === "" ? "MANEUVER UNKNOWN" : "DISTANCE"
                    color: Theme.textSecondary
                    font.family: Theme.fontDisplay
                    font.pixelSize: 9
                    font.bold: true
                    font.letterSpacing: 1.0
                }
            }
        }

        Text {
            width: parent.width
            text: root.navigationActive
                ? (root.remaining !== "" ? root.remaining + " LEFT" : "") +
                  (root.remaining !== "" && root.eta !== "" ? "  •  " : "") +
                  (root.eta !== "" ? "ETA " + root.eta : "")
                : "START NAVIGATION ON PHONE"
            color: Theme.textSecondary
            font.family: Theme.fontDisplay
            font.pixelSize: 10
            horizontalAlignment: Text.AlignHCenter
            elide: Text.ElideRight
        }

        // Street Name Banner
        Rectangle {
            width: parent.width
            height: 38
            radius: 6
            color: "#0B0E14"
            border.color: Theme.cardBorder
            border.width: 1

            Text {
                anchors.centerIn: parent
                text: root.navigationActive && root.street !== "" ? root.street : root.statusText
                color: Theme.textPrimary
                font.family: Theme.fontDisplay
                font.pixelSize: 13
                font.bold: true
                elide: Text.ElideRight
                width: parent.width - 20
                horizontalAlignment: Text.AlignHCenter
            }
        }
    }
}
