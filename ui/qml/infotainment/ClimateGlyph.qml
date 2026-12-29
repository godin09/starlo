import QtQuick

// Small line glyphs for the Climate page (24 x 24 design grid, same stroke style as CockpitIcon).
// kinds: fan, seatHeat, recirc, chevronUp, chevronDown, ventFace, ventFeet, ventBoth, defrost
Canvas {
    id: g
    property string kind: "fan"
    property color ink: Theme.icon
    property real lineW: 1.7
    implicitWidth: 24
    implicitHeight: 24
    onKindChanged: requestPaint()
    onInkChanged: requestPaint()
    onLineWChanged: requestPaint()
    onWidthChanged: requestPaint()
    onHeightChanged: requestPaint()

    onPaint: {
        var c = getContext("2d")
        c.clearRect(0, 0, width, height)
        c.save()
        c.scale(width / 24, height / 24)
        c.strokeStyle = ink
        c.fillStyle = ink
        c.lineWidth = lineW
        c.lineCap = "round"
        c.lineJoin = "round"

        // arrow head at (x, y) pointing along angle `a` (radians)
        function head(x, y, a, s) {
            c.beginPath()
            c.moveTo(x + s * Math.cos(a + 2.6), y + s * Math.sin(a + 2.6))
            c.lineTo(x, y)
            c.lineTo(x + s * Math.cos(a - 2.6), y + s * Math.sin(a - 2.6))
            c.stroke()
        }
        // person seen from the side, facing right
        function person() {
            c.beginPath(); c.arc(8, 5, 2.2, 0, Math.PI * 2); c.stroke()
            c.beginPath(); c.moveTo(8, 8.6); c.lineTo(7.4, 15); c.lineTo(14, 15); c.lineTo(14, 21); c.stroke()
        }

        switch (kind) {
        case "fan":
            c.translate(12, 12)
            for (var i = 0; i < 3; i++) {
                c.beginPath()
                c.moveTo(0, -2.4)
                c.bezierCurveTo(4, -3.5, 6.5, -8.5, 2.5, -10)
                c.bezierCurveTo(-1.5, -11, -3, -6, 0, -2.4)
                c.stroke()
                c.rotate(2 * Math.PI / 3)
            }
            c.beginPath(); c.arc(0, 0, 1.5, 0, Math.PI * 2); c.stroke()
            break
        case "seatHeat":
            c.beginPath(); c.moveTo(4.5, 3); c.lineTo(8.5, 15); c.lineTo(16, 15); c.stroke()
            c.beginPath(); c.moveTo(11, 15); c.lineTo(11, 21); c.stroke()
            c.beginPath(); c.moveTo(7, 21); c.lineTo(15, 21); c.stroke()
            for (var k = 0; k < 3; k++) {
                var x = 12 + k * 4.2
                c.beginPath(); c.moveTo(x, 11)
                c.quadraticCurveTo(x - 2, 8.5, x, 6.5)
                c.quadraticCurveTo(x + 2, 4.5, x, 2.5)
                c.stroke()
            }
            break
        case "recirc":
            c.beginPath(); c.arc(12, 12, 8.6, -1.2, 4.2); c.stroke()
            head(12 + 8.6 * Math.cos(4.2), 12 + 8.6 * Math.sin(4.2), 4.2 + Math.PI / 2, 4)
            c.beginPath(); c.arc(12, 9.2, 1.7, 0, Math.PI * 2); c.stroke()
            c.beginPath(); c.moveTo(8.6, 17); c.quadraticCurveTo(12, 11.4, 15.4, 17); c.stroke()
            break
        case "chevronUp":
            c.lineWidth = 3.2
            c.beginPath(); c.moveTo(4.5, 15.5); c.lineTo(12, 8); c.lineTo(19.5, 15.5); c.stroke()
            break
        case "chevronDown":
            c.lineWidth = 3.2
            c.beginPath(); c.moveTo(4.5, 8.5); c.lineTo(12, 16); c.lineTo(19.5, 8.5); c.stroke()
            break
        case "ventFace":
            person()
            c.beginPath(); c.moveTo(22, 5); c.lineTo(13.5, 5); c.stroke(); head(13.5, 5, Math.PI, 3.2)
            break
        case "ventFeet":
            person()
            c.beginPath(); c.moveTo(22, 20); c.lineTo(17.5, 20); c.stroke(); head(17.5, 20, Math.PI, 3.2)
            break
        case "ventBoth":
            person()
            c.beginPath(); c.moveTo(22, 5); c.lineTo(13.5, 5); c.stroke(); head(13.5, 5, Math.PI, 3.2)
            c.beginPath(); c.moveTo(22, 20); c.lineTo(17.5, 20); c.stroke(); head(17.5, 20, Math.PI, 3.2)
            break
        case "defrost":
            c.beginPath(); c.moveTo(2.5, 19); c.quadraticCurveTo(12, 5, 21.5, 19); c.closePath(); c.stroke()
            for (var d = 0; d < 3; d++) {
                var dx = 8 + d * 4
                c.beginPath(); c.moveTo(dx, 16); c.quadraticCurveTo(dx - 1.6, 14, dx, 12.5); c.quadraticCurveTo(dx + 1.6, 11, dx, 9.5); c.stroke()
            }
            break
        }
        c.restore()
    }
}
