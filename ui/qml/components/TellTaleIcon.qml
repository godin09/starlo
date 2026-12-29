import QtQuick

Item {
    id: root
    width: 28
    height: 28

    property string iconType: "headlights" // headlights, low_fuel, battery, ids, check_engine
    property bool active: false
    property color activeColor: Theme.accentAmber
    property color dimmedColor: "#2A3442"

    Canvas {
        id: canvas
        anchors.fill: parent
        renderTarget: Canvas.FramebufferObject

        onPaint: {
            var ctx = getContext("2d");
            ctx.reset();
            ctx.clearRect(0, 0, width, height);
            ctx.lineWidth = 1.8;
            ctx.lineCap = "round";
            ctx.lineJoin = "round";
            ctx.strokeStyle = root.active ? root.activeColor : root.dimmedColor;
            ctx.fillStyle = root.active ? root.activeColor : root.dimmedColor;

            var w = width;
            var h = height;

            if (root.iconType === "headlights") {
                // Headlight dome and beam rays
                ctx.beginPath();
                ctx.arc(w * 0.42, h * 0.5, h * 0.32, -Math.PI / 2, Math.PI / 2, false);
                ctx.stroke();
                // 3 Light Rays
                ctx.beginPath();
                ctx.moveTo(w * 0.52, h * 0.32); ctx.lineTo(w * 0.85, h * 0.28);
                ctx.moveTo(w * 0.55, h * 0.50); ctx.lineTo(w * 0.88, h * 0.50);
                ctx.moveTo(w * 0.52, h * 0.68); ctx.lineTo(w * 0.85, h * 0.72);
                ctx.stroke();
            } else if (root.iconType === "low_fuel") {
                // Gas pump silhouette
                ctx.beginPath();
                ctx.rect(w * 0.25, h * 0.25, w * 0.38, h * 0.55);
                ctx.stroke();
                // Pump window
                ctx.beginPath();
                ctx.rect(w * 0.32, h * 0.32, w * 0.24, h * 0.20);
                ctx.stroke();
                // Pump nozzle hose
                ctx.beginPath();
                ctx.moveTo(w * 0.63, h * 0.40);
                ctx.lineTo(w * 0.78, h * 0.40);
                ctx.lineTo(w * 0.78, h * 0.75);
                ctx.stroke();
            } else if (root.iconType === "battery") {
                // Battery body
                ctx.beginPath();
                ctx.rect(w * 0.22, h * 0.30, w * 0.56, h * 0.45);
                ctx.stroke();
                // Positive & Negative terminals
                ctx.fillRect(w * 0.30, h * 0.22, w * 0.12, h * 0.08);
                ctx.fillRect(w * 0.58, h * 0.22, w * 0.12, h * 0.08);
                // Mini + and - inside
                ctx.beginPath();
                ctx.moveTo(w * 0.32, h * 0.52); ctx.lineTo(w * 0.42, h * 0.52);
                ctx.moveTo(w * 0.37, h * 0.47); ctx.lineTo(w * 0.37, h * 0.57);
                ctx.moveTo(w * 0.58, h * 0.52); ctx.lineTo(w * 0.68, h * 0.52);
                ctx.stroke();
            } else if (root.iconType === "ids") {
                // Security Shield / Lock
                ctx.beginPath();
                ctx.moveTo(w * 0.5, h * 0.18);
                ctx.lineTo(w * 0.78, h * 0.28);
                ctx.lineTo(w * 0.78, h * 0.58);
                ctx.quadraticCurveTo(w * 0.5, h * 0.88, w * 0.5, h * 0.88);
                ctx.quadraticCurveTo(w * 0.22, h * 0.58, w * 0.22, h * 0.28);
                ctx.closePath();
                ctx.stroke();
                // Central checkmark or lock core
                if (root.active) {
                    ctx.beginPath();
                    ctx.moveTo(w * 0.38, h * 0.52);
                    ctx.lineTo(w * 0.47, h * 0.61);
                    ctx.lineTo(w * 0.64, h * 0.42);
                    ctx.stroke();
                }
            } else if (root.iconType === "check_engine") {
                // Engine block outline
                ctx.beginPath();
                ctx.rect(w * 0.25, h * 0.35, w * 0.50, h * 0.40);
                ctx.stroke();
                ctx.fillRect(w * 0.18, h * 0.42, w * 0.07, h * 0.18);
                ctx.fillRect(w * 0.75, h * 0.48, w * 0.10, h * 0.15);
            }
        }
    }

    onActiveChanged: canvas.requestPaint()
    onActiveColorChanged: canvas.requestPaint()
}
