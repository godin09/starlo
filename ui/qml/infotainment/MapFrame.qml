import QtQuick

// Rounded frame drawn over the map card. Qt Quick clips rectangularly, so
// the corners outside the radius are painted in the cabin background colour
// and the green map border is stroked on top.
Canvas {
    id: frame
    property color outside: Theme.bg
    property color stroke: Theme.mapFrame
    property real radius: Theme.radius
    property real lineWidth: 2
    onWidthChanged: requestPaint()
    onOutsideChanged: requestPaint()
    onStrokeChanged: requestPaint()
    onHeightChanged: requestPaint()
    onPaint: {
        var c = getContext("2d")
        c.clearRect(0, 0, width, height)
        var r = radius, w = width, h = height
        function rounded(inset) {
            c.beginPath()
            c.moveTo(r, inset)
            c.lineTo(w - r, inset); c.arcTo(w - inset, inset, w - inset, r, r - inset)
            c.lineTo(w - inset, h - r); c.arcTo(w - inset, h - inset, w - r, h - inset, r - inset)
            c.lineTo(r, h - inset); c.arcTo(inset, h - inset, inset, h - r, r - inset)
            c.lineTo(inset, r); c.arcTo(inset, inset, r, inset, r - inset)
            c.closePath()
        }
        // Corner masks: paint the area outside each rounded corner.
        c.fillStyle = outside
        var corners = [[0, 0, 1, 1], [w, 0, -1, 1], [w, h, -1, -1], [0, h, 1, -1]]
        for (var i = 0; i < 4; ++i) {
            var x = corners[i][0], y = corners[i][1], sx = corners[i][2], sy = corners[i][3]
            c.beginPath()
            c.moveTo(x, y)
            c.lineTo(x + sx * r, y)
            c.arcTo(x, y, x, y + sy * r, r)
            c.closePath()
            c.fill()
        }
        c.strokeStyle = stroke
        c.lineWidth = lineWidth
        rounded(lineWidth / 2)
        c.stroke()
    }
}
