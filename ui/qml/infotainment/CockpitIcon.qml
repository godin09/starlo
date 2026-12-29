import QtQuick

// Line icon with a soft glow in its own colour (Theme.glowBlur).
// The canvas extends `pad` px beyond the item so the glow is not clipped;
// layout size is unchanged.
Item {
    id: icon
    property string kind: "map"
    property color ink: Theme.icon
    property real glow: Theme.glowBlur
    implicitWidth: 28
    implicitHeight: 28
    onKindChanged: canvas.requestPaint()
    onInkChanged: canvas.requestPaint()
    onGlowChanged: canvas.requestPaint()
    onWidthChanged: canvas.requestPaint()
    onHeightChanged: canvas.requestPaint()
    Canvas {
    id: canvas
    readonly property real pad: Math.ceil(icon.glow * 1.5)
    x: -pad; y: -pad
    width: icon.width + 2 * pad
    height: icon.height + 2 * pad
    onPaint: {
        var c = getContext("2d")
        var ink = icon.ink, kind = icon.kind
        c.clearRect(0, 0, width, height)
        c.save()
        c.translate(pad, pad)
        c.scale(icon.width / 24, icon.height / 24)
        if (icon.glow > 0) {
            c.shadowColor = Qt.rgba(ink.r, ink.g, ink.b, 0.85 * ink.a)
            c.shadowBlur = icon.glow
            c.shadowOffsetX = 0
            c.shadowOffsetY = 0
        }
        c.strokeStyle = ink
        c.fillStyle = ink
        c.lineWidth = 1.65
        c.lineCap = "round"
        c.lineJoin = "round"
        c.beginPath()
        switch (kind) {
        case "map":
            c.moveTo(3, 5); c.lineTo(9, 3); c.lineTo(15, 5); c.lineTo(21, 3)
            c.lineTo(21, 19); c.lineTo(15, 21); c.lineTo(9, 19); c.lineTo(3, 21); c.closePath()
            c.moveTo(9, 3); c.lineTo(9, 19); c.moveTo(15, 5); c.lineTo(15, 21); break
        case "navigate":   // navigation arrowhead (Maps tab)
            c.moveTo(12, 3); c.lineTo(20, 21); c.lineTo(12, 16.5); c.lineTo(4, 21); c.closePath(); break
        case "music":
            c.moveTo(9, 18); c.lineTo(9, 5); c.lineTo(20, 3); c.lineTo(20, 16)
            c.moveTo(9, 9); c.lineTo(20, 7)
            c.moveTo(9, 18); c.ellipse(3, 15, 6, 6)
            c.moveTo(20, 16); c.ellipse(14, 13, 6, 6); break
        case "battery":
            c.rect(2, 6, 18, 12); c.moveTo(22, 10); c.lineTo(22, 14); break
        case "voltage":
            c.moveTo(13, 2); c.lineTo(5, 13); c.lineTo(11, 13); c.lineTo(10, 22)
            c.lineTo(19, 10); c.lineTo(13, 10); c.closePath(); break
        case "settings":
            // Gear: 8 rectangular teeth around a ring, hollow centre.
            for (var t = 0; t < 8; ++t) {
                var ang = t * Math.PI / 4, ca = Math.cos(ang), sa = Math.sin(ang)
                var px = -sa, py = ca, w2 = 1.9
                c.moveTo(12 + 7.2 * ca + w2 * px, 12 + 7.2 * sa + w2 * py)
                c.lineTo(12 + 10 * ca + w2 * px, 12 + 10 * sa + w2 * py)
                c.lineTo(12 + 10 * ca - w2 * px, 12 + 10 * sa - w2 * py)
                c.lineTo(12 + 7.2 * ca - w2 * px, 12 + 7.2 * sa - w2 * py)
            }
            c.moveTo(19.2, 12); c.arc(12, 12, 7.2, 0, Math.PI * 2)
            c.moveTo(15, 12); c.arc(12, 12, 3, 0, Math.PI * 2); break
        case "sun":
            c.moveTo(16, 12); c.arc(12, 12, 4, 0, Math.PI * 2)
            for (var r = 0; r < 8; ++r) {
                var ra = r * Math.PI / 4
                c.moveTo(12 + 7 * Math.cos(ra), 12 + 7 * Math.sin(ra))
                c.lineTo(12 + 9.5 * Math.cos(ra), 12 + 9.5 * Math.sin(ra))
            }
            break
        case "moon":
            c.moveTo(20, 14.5)
            c.bezierCurveTo(18.6, 18.4, 15, 21, 11.2, 20.6)
            c.bezierCurveTo(6.6, 20.2, 3.2, 16.2, 3.6, 11.6)
            c.bezierCurveTo(4, 7.6, 6.8, 4.6, 10.4, 3.8)
            c.bezierCurveTo(8.4, 7.4, 9.2, 12, 12.4, 14.4)
            c.bezierCurveTo(14.8, 16, 17.8, 16.1, 20, 14.5); break
        case "call":
            // Telephone handset.
            c.moveTo(6.5, 3.5); c.lineTo(9.5, 3.5); c.lineTo(11, 7.5); c.lineTo(9, 9)
            c.bezierCurveTo(10, 11.5, 12.5, 14, 15, 15); c.lineTo(16.5, 13); c.lineTo(20.5, 14.5)
            c.lineTo(20.5, 17.5); c.bezierCurveTo(20.5, 19, 19.5, 20.5, 18, 20.5)
            c.bezierCurveTo(10, 20, 4, 14, 3.5, 6); c.bezierCurveTo(3.5, 4.5, 5, 3.5, 6.5, 3.5); break
        case "callEnd":
            // Handset rotated down (hang up).
            c.moveTo(2.5, 14); c.bezierCurveTo(8, 8.5, 16, 8.5, 21.5, 14)
            c.lineTo(19.5, 17); c.lineTo(16, 15.5); c.lineTo(16, 13)
            c.bezierCurveTo(13.5, 12, 10.5, 12, 8, 13); c.lineTo(8, 15.5); c.lineTo(4.5, 17); c.closePath(); break
        case "phone":
            c.rect(6, 2, 12, 20); c.moveTo(10, 18); c.lineTo(14, 18); break
        case "left":
            c.moveTo(18, 21); c.lineTo(18, 10); c.quadraticCurveTo(18, 6, 14, 6)
            c.lineTo(5, 6); c.moveTo(10, 1); c.lineTo(5, 6); c.lineTo(10, 11); break
        case "right":
            c.moveTo(6, 21); c.lineTo(6, 10); c.quadraticCurveTo(6, 6, 10, 6)
            c.lineTo(19, 6); c.moveTo(14, 1); c.lineTo(19, 6); c.lineTo(14, 11); break
        case "straight":
            c.moveTo(12, 21); c.lineTo(12, 3); c.moveTo(5, 10); c.lineTo(12, 3); c.lineTo(19, 10); break
        case "uturn":
            c.moveTo(5, 21); c.lineTo(5, 9); c.bezierCurveTo(5, 1, 19, 1, 19, 9)
            c.lineTo(19, 18); c.moveTo(14, 13); c.lineTo(19, 18); c.lineTo(23, 13); break
        case "roundabout":
            c.arc(12,12,7,Math.PI/2,Math.PI*2); c.lineTo(23,12)
            c.moveTo(19,8); c.lineTo(23,12); c.lineTo(19,16); break
        case "play":
            c.moveTo(8,4); c.lineTo(20,12); c.lineTo(8,20); c.closePath(); c.fill(); break
        case "previous":
            c.lineWidth = 2.4; c.moveTo(5.5,5); c.lineTo(5.5,19); c.stroke(); c.beginPath()
            c.moveTo(19,5); c.lineTo(8.5,12); c.lineTo(19,19); c.closePath(); c.fill(); break
        case "next":
            c.lineWidth = 2.4; c.moveTo(18.5,5); c.lineTo(18.5,19); c.stroke(); c.beginPath()
            c.moveTo(5,5); c.lineTo(15.5,12); c.lineTo(5,19); c.closePath(); c.fill(); break
        case "pause":
            c.rect(6.5,5,3.6,14); c.rect(13.9,5,3.6,14); c.fill(); break
        case "shuffle":
            c.moveTo(3,7); c.lineTo(7,7); c.bezierCurveTo(12,7, 12,17, 17,17); c.lineTo(20,17)
            c.moveTo(3,17); c.lineTo(7,17); c.bezierCurveTo(9.5,17, 10.5,14.5, 11.3,12.6)
            c.moveTo(12.7,11.4); c.bezierCurveTo(13.5,9.5, 14.5,7, 17,7); c.lineTo(20,7)
            c.moveTo(17.5,4.5); c.lineTo(20,7); c.lineTo(17.5,9.5)
            c.moveTo(17.5,14.5); c.lineTo(20,17); c.lineTo(17.5,19.5); break
        case "repeat":
            c.moveTo(7,6.5); c.lineTo(17,6.5); c.quadraticCurveTo(20,6.5, 20,9.5); c.lineTo(20,12)
            c.moveTo(17,18); c.lineTo(7,18); c.quadraticCurveTo(4,18, 4,15); c.lineTo(4,12.5)
            c.moveTo(9.5,4); c.lineTo(7,6.5); c.lineTo(9.5,9)
            c.moveTo(14.5,15.5); c.lineTo(17,18); c.lineTo(14.5,20.5); break
        case "mic":
            c.moveTo(15,6); c.lineTo(15,12); c.arc(12,12,3,0,Math.PI,false); c.lineTo(9,6); c.arc(12,6,3,Math.PI,0,false)
            c.moveTo(18.5,11.5); c.bezierCurveTo(18.5,15.5,15.5,18,12,18); c.bezierCurveTo(8.5,18,5.5,15.5,5.5,11.5)
            c.moveTo(12,18); c.lineTo(12,21.5); c.moveTo(8.5,21.5); c.lineTo(15.5,21.5); break
        case "minus":
            c.moveTo(6,12); c.lineTo(18,12); break
        case "plus":
            c.moveTo(6,12); c.lineTo(18,12); c.moveTo(12,6); c.lineTo(12,18); break
        case "chevron":
            c.moveTo(9,5); c.lineTo(16,12); c.lineTo(9,19); break
        case "home":
            c.moveTo(3,11); c.lineTo(12,3); c.lineTo(21,11)
            c.moveTo(5,9.5); c.lineTo(5,21); c.lineTo(19,21); c.lineTo(19,9.5)
            c.moveTo(10,21); c.lineTo(10,15); c.lineTo(14,15); c.lineTo(14,21); break
        case "bluetooth":
            c.moveTo(6,7); c.lineTo(17,16.5); c.lineTo(12,21); c.lineTo(12,3)
            c.lineTo(17,7.5); c.lineTo(6,17); break
        case "link":
            c.rect(3,4,18,6); c.rect(3,14,18,6)
            c.moveTo(7,7); c.lineTo(7.5,7); c.moveTo(7,17); c.lineTo(7.5,17); break
        case "gps":
            c.moveTo(12,22); c.bezierCurveTo(5,14,5,11,5,9.5); c.arc(12,9.5,7,Math.PI,0)
            c.bezierCurveTo(19,11,19,14,12,22)
            c.moveTo(14.5,9.5); c.arc(12,9.5,2.5,0,Math.PI*2); break
        case "alert":
            c.moveTo(12,3); c.lineTo(22,20); c.lineTo(2,20); c.closePath()
            c.moveTo(12,9); c.lineTo(12,14); c.moveTo(12,17); c.lineTo(12,17.2); break
        case "check":
            c.arc(12,12,9,0,Math.PI*2); c.moveTo(8,12.5); c.lineTo(11,15.5); c.lineTo(16.5,9); break
        case "info":
            c.arc(12,12,9,0,Math.PI*2); c.moveTo(12,11); c.lineTo(12,17); c.moveTo(12,7.5); c.lineTo(12,7.7); break
        case "volume":
            c.moveTo(3,9); c.lineTo(7,9); c.lineTo(12,4); c.lineTo(12,20); c.lineTo(7,15); c.lineTo(3,15); c.closePath()
            c.moveTo(15.5,9); c.quadraticCurveTo(17.5,12,15.5,15)
            c.moveTo(18.5,6); c.quadraticCurveTo(22.5,12,18.5,18); break
        case "mute":
            c.moveTo(3,9); c.lineTo(7,9); c.lineTo(12,4); c.lineTo(12,20); c.lineTo(7,15); c.lineTo(3,15); c.closePath()
            c.moveTo(16,9); c.lineTo(22,15); c.moveTo(22,9); c.lineTo(16,15); break
        case "recenter":
            c.moveTo(12,3); c.lineTo(19,21); c.lineTo(12,17); c.lineTo(5,21); c.closePath(); break
        case "power":
            var pa0 = -Math.PI/2 + 0.75, pa1 = -Math.PI/2 + 2*Math.PI - 0.75
            c.moveTo(12, 2.5); c.lineTo(12, 12)
            c.moveTo(12 + 8.5*Math.cos(pa0), 13 + 8.5*Math.sin(pa0))
            c.arc(12, 13, 8.5, pa0, pa1); break
        case "search":
            c.moveTo(16.5, 10); c.arc(10, 10, 6.5, 0, Math.PI*2)
            c.moveTo(15, 15); c.lineTo(21, 21); break
        case "temperature":
            c.moveTo(10, 14.5); c.lineTo(10, 5); c.arc(12, 5, 2, Math.PI, 0); c.lineTo(14, 14.5)
            c.arc(12, 17.5, 3.6, -0.98, Math.PI + 0.98)
            c.moveTo(12, 9); c.lineTo(12, 16)
            c.moveTo(17, 6); c.lineTo(19, 6); c.moveTo(17, 9); c.lineTo(19, 9); break
        case "fuel":
            c.rect(4,4,10,17); c.moveTo(6,9); c.lineTo(12,9)
            c.moveTo(14,10); c.lineTo(18,13); c.lineTo(18,19); c.quadraticCurveTo(18,21,19.5,21)
            c.quadraticCurveTo(21,21,21,19); c.lineTo(21,9); c.lineTo(18,6); break
        default:
            c.arc(12,12,8,0,Math.PI*2); c.moveTo(12,7); c.lineTo(12,12); c.moveTo(12,16); c.lineTo(12,16.5); break
        }
        c.stroke()
        c.restore()
    }
}
}
