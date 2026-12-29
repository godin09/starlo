import QtQuick

Item {
    id: root
    width: Theme.centerZoneWidth
    height: Theme.mainContentHeight

    property real currentSpeed: 0.0
    property real maxSpeed: 180.0
    property string activeGear: "D"
    property real displayedSpeed: 0.0

    // Ignition Startup Sweep Animation
    property real sweepValue: 0.0
    property bool ignitionSweepActive: true

    SequentialAnimation {
        id: ignitionAnimation
        running: true
        PauseAnimation { duration: 200 }
        NumberAnimation {
            target: root
            property: "sweepValue"
            from: 0.0
            to: 180.0
            duration: 650
            easing.type: Easing.OutCubic
        }
        NumberAnimation {
            target: root
            property: "sweepValue"
            from: 180.0
            to: 0.0
            duration: 550
            easing.type: Easing.InCubic
        }
        onFinished: {
            root.ignitionSweepActive = false;
        }
    }

    // Dynamic Speed Value Selection (Ignition Sweep vs Live Telemetry)
    Binding {
        target: root
        property: "displayedSpeed"
        value: root.ignitionSweepActive ? root.sweepValue : root.currentSpeed
    }

    Behavior on displayedSpeed {
        enabled: !root.ignitionSweepActive
        NumberAnimation { duration: 60; easing.type: Easing.Linear }
    }

    Canvas {
        id: gaugeCanvas
        anchors.fill: parent
        renderTarget: Canvas.FramebufferObject

        onPaint: {
            var ctx = getContext("2d");
            ctx.reset();
            ctx.clearRect(0, 0, width, height);

            var cx = width / 2;
            var cy = (height / 2) - 10;
            var radius = 142;

            // Gauge Angle Geometry (220 degree sweep: from 140 deg to 400 deg)
            var startAngle = (140 * Math.PI) / 180;
            var totalAngle = (260 * Math.PI) / 180;
            var endAngle = startAngle + totalAngle;

            // 1. Outer Background Track Arc
            ctx.beginPath();
            ctx.arc(cx, cy, radius, startAngle, endAngle, false);
            ctx.lineWidth = 4;
            ctx.strokeStyle = "#1A2230";
            ctx.stroke();

            // 2. Active Speed Arc
            var speedRatio = Math.max(0.0, Math.min(1.0, root.displayedSpeed / root.maxSpeed));
            var currentAngle = startAngle + (speedRatio * totalAngle);

            if (speedRatio > 0.005) {
                ctx.beginPath();
                ctx.arc(cx, cy, radius, startAngle, currentAngle, false);
                ctx.lineWidth = 5;

                // Dynamic Gradient Arc (Emerald -> Amber -> Red)
                var grad = ctx.createLinearGradient(cx - radius, cy, cx + radius, cy);
                grad.addColorStop(0.0, Theme.accentEmerald);
                grad.addColorStop(0.5, Theme.accentCyan);
                grad.addColorStop(0.85, Theme.accentAmber);
                grad.addColorStop(1.0, Theme.alertRed);

                ctx.strokeStyle = grad;
                ctx.stroke();
            }

            // 3. Precision Tick Marks (Every 10 km/h and Major at 20 km/h)
            for (var s = 0; s <= 180; s += 10) {
                var tRatio = s / 180.0;
                var tAngle = startAngle + (tRatio * totalAngle);
                var isMajor = (s % 20 === 0);

                var rOuter = radius - 8;
                var rInner = isMajor ? (radius - 22) : (radius - 14);

                var x1 = cx + rOuter * Math.cos(tAngle);
                var y1 = cy + rOuter * Math.sin(tAngle);
                var x2 = cx + rInner * Math.cos(tAngle);
                var y2 = cy + rInner * Math.sin(tAngle);

                ctx.beginPath();
                ctx.moveTo(x1, y1);
                ctx.lineTo(x2, y2);
                ctx.lineWidth = isMajor ? 2.2 : 1.2;
                ctx.strokeStyle = (s <= root.displayedSpeed) ? "#FFFFFF" : "#334155";
                ctx.stroke();

                // Numbers at Major Ticks
                if (isMajor) {
                    var rText = radius - 35;
                    var xt = cx + rText * Math.cos(tAngle);
                    var yt = cy + rText * Math.sin(tAngle) + 4;

                    ctx.fillStyle = (s <= root.displayedSpeed) ? "#F8FAFC" : "#64748B";
                    ctx.font = "bold 11px '" + Theme.fontNumeric + "'";
                    ctx.textAlign = "center";
                    ctx.fillText(s.toString(), xt, yt);
                }
            }

            // 4. Precision Needle Indicator
            var needleLength = radius - 16;
            var nx = cx + needleLength * Math.cos(currentAngle);
            var ny = cy + needleLength * Math.sin(currentAngle);

            ctx.beginPath();
            ctx.moveTo(cx, cy);
            ctx.lineTo(nx, ny);
            ctx.lineWidth = 2.5;
            ctx.strokeStyle = Theme.accentAmber;
            ctx.stroke();

            // Center Needle Pivot Disc
            ctx.beginPath();
            ctx.arc(cx, cy, 8, 0, 2 * Math.PI, false);
            ctx.fillStyle = "#1E2530";
            ctx.fill();
            ctx.lineWidth = 2;
            ctx.strokeStyle = Theme.accentAmber;
            ctx.stroke();
        }
    }

    onDisplayedSpeedChanged: gaugeCanvas.requestPaint()

    // Center Large Digital Readout (Tabular Fixed-Width Monospace to eliminate jitter)
    Column {
        anchors.centerIn: parent
        anchors.verticalCenterOffset: 12
        spacing: 0

        Text {
            id: speedValueText
            text: Math.round(root.displayedSpeed).toString()
            color: Theme.textPrimary
            font.family: Theme.fontNumeric
            font.pixelSize: 64
            font.bold: true
            anchors.horizontalCenter: parent.horizontalCenter
            horizontalAlignment: Text.AlignHCenter
        }

        Text {
            text: "KM/H"
            color: Theme.textSecondary
            font.family: Theme.fontDisplay
            font.pixelSize: 13
            font.bold: true
            font.letterSpacing: 2.0
            anchors.horizontalCenter: parent.horizontalCenter
        }
    }

    // Transmission Gear Indicator (P R N D)
    Rectangle {
        anchors.bottom: parent.bottom
        anchors.bottomMargin: 18
        anchors.horizontalCenter: parent.horizontalCenter
        width: 170
        height: 36
        radius: 18
        color: "#0F141E"
        border.color: Theme.cardBorder
        border.width: 1

        Row {
            anchors.centerIn: parent
            spacing: 20

            Repeater {
                model: ["P", "R", "N", "D"]
                delegate: Text {
                    text: modelData
                    color: root.activeGear === modelData ? Theme.accentCyan : Theme.textMuted
                    font.family: Theme.fontDisplay
                    font.pixelSize: 14
                    font.bold: true
                    scale: root.activeGear === modelData ? 1.25 : 1.0

                    Behavior on scale {
                        NumberAnimation { duration: 150 }
                    }
                }
            }
        }
    }
}
