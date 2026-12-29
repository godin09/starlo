import QtQuick

// Seat seen from the side with airflow arrows in front of it (Climate page).
// Not mirrored: the occupant faces right. `mirror` flips it for the passenger side.
Canvas {
    id: seat
    property bool mirror: false
    property bool on: true
    property bool face: true
    property bool feet: false
    property bool defrost: false
    property int fan: 3          // 0..7, sets how strong the arrows are drawn
    property int heat: 0         // seat heating 0..3
    property color body: Theme.icon
    property color air: Theme.accentSky
    property color warm: Theme.stateError
    implicitWidth: 150
    implicitHeight: 190

    Component.onCompleted: requestPaint()
    onMirrorChanged: requestPaint()
    onOnChanged: requestPaint()
    onFaceChanged: requestPaint()
    onFeetChanged: requestPaint()
    onDefrostChanged: requestPaint()
    onFanChanged: requestPaint()
    onHeatChanged: requestPaint()
    onBodyChanged: requestPaint()
    onAirChanged: requestPaint()
    onWarmChanged: requestPaint()
    onWidthChanged: requestPaint()
    onHeightChanged: requestPaint()

    onPaint: {
        var c = getContext("2d")
        c.clearRect(0, 0, width, height)
        c.save()
        c.scale(width / 150, height / 190)
        if (mirror) { c.translate(150, 0); c.scale(-1, 1) }
        c.lineCap = "round"
        c.lineJoin = "round"
        var a = on ? 1 : 0.35

        function rgba(col, al) { return Qt.rgba(col.r, col.g, col.b, Math.min(1, col.a * al)) }
        function bar(x0, y0, x1, y1, w, col) {
            c.beginPath(); c.moveTo(x0, y0); c.lineTo(x1, y1)
            c.lineWidth = w; c.strokeStyle = col; c.stroke()
        }
        // outlined seat part: thick stroke, hollow it out, optionally fill with heat colour
        function part(x0, y0, x1, y1, w, heated) {
            bar(x0, y0, x1, y1, w, rgba(body, 0.7 * a))
            c.globalCompositeOperation = "destination-out"
            bar(x0, y0, x1, y1, w - 7, "#000000")
            c.globalCompositeOperation = "source-over"
            if (heated && heat > 0) bar(x0, y0, x1, y1, w - 7, rgba(warm, 0.17 * heat))
        }
        // curved airflow line with an arrow head
        function flow(x0, y0, x1, y1, bend, col) {
            var cx = (x0 + x1) / 2, cy = (y0 + y1) / 2 + bend
            c.beginPath(); c.moveTo(x0, y0); c.quadraticCurveTo(cx, cy, x1, y1)
            c.lineWidth = 3.2; c.strokeStyle = col; c.stroke()
            var ang = Math.atan2(y1 - cy, x1 - cx)
            c.beginPath()
            c.moveTo(x1 + 9 * Math.cos(ang + 2.6), y1 + 9 * Math.sin(ang + 2.6))
            c.lineTo(x1, y1)
            c.lineTo(x1 + 9 * Math.cos(ang - 2.6), y1 + 9 * Math.sin(ang - 2.6))
            c.stroke()
        }

        // pedestal, cushion, backrest, headrest
        bar(64, 146, 64, 172, 8, rgba(body, 0.3 * a))
        bar(36, 177, 94, 177, 6, rgba(body, 0.3 * a))
        part(44, 140, 98, 134, 26, true)
        part(54, 58, 42, 118, 30, true)
        part(59, 17, 58, 28, 22, false)

        if (on) {
            var s = 0.4 + 0.6 * fan / 7
            var col = rgba(air, s)
            if (face && !defrost) {
                flow(146, 14, 86, 22, -6, col)
                flow(146, 30, 86, 31, 0, col)
                flow(146, 46, 86, 40, 6, col)
            }
            if (feet && !defrost) {
                flow(146, 148, 104, 156, 4, col)
                flow(146, 166, 104, 168, 0, col)
            }
            if (defrost) {
                flow(104, 70, 118, 14, -8, col)
                flow(122, 76, 136, 22, -8, col)
                flow(140, 82, 148, 34, -6, col)
            }
        }
        c.restore()
    }
}
