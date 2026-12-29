import QtQuick
import QtQuick.Window

// Boot splash (v14: 3 s hold after the full logo).
//   The Visteon "V" emblem (the original two-piece mark) pops up in orange,
//   a violet glow blooms behind it, the V lifts up and the VISTEON letters
//   rise in one by one in orange with a soft violet glow, then an orange
//   underline draws across and everything fades into the cockpit.
//
// Smoothness: every graphic is painted ONCE (Canvas, on load). The motion
// only animates opacity / scale / position, mostly with Animators that run on
// the scene-graph render thread, so nothing is repainted per frame and the
// animation does not stutter while the cockpit loads underneath.
//
// Timing starts when startupAudio.running becomes true, so it stays in step
// with intro.wav. The splash fades out at 11.6 s (3 s hold on the full logo);
// the tail of intro.wav finishes playing over the cockpit.
Item {
    id: introRoot
    anchors.fill: parent
    z: 9999
    visible: true

    signal finished()
    signal startTimeline()

    // Palette: orange emblem + letters, violet glow (our Plum / Night Indigo theme).
    readonly property color bgTop:    "#1A0B24"
    readonly property color bgBottom: "#0B0612"
    readonly property string orangeLight: "#FFC46B"
    readonly property string orange:      "#F59E0B"
    readonly property string orangeDeep:  "#C2410C"
    readonly property string letterInk:   "#FFB347"
    readonly property string violetGlow:  "rgba(190,110,235,0.95)"

    readonly property real cx: width / 2
    readonly property real cy: height / 2
    readonly property real wordY: cy + 70          // centre line of VISTEON
    readonly property real emblemFinalY: cy - 82   // V centre after it lifts

    // Start sound + animation only once the first frame is on screen and the
    // cockpit behind has finished its heavy first layout. Starting earlier made
    // the first second jump (the opening frames were never shown).
    property bool firstFrameShown: false
    Connections {
        target: introRoot.Window.window
        enabled: !introRoot.firstFrameShown
        function onFrameSwapped() { introRoot.firstFrameShown = true; settle.start() }
    }
    Timer { id: settle; interval: 450; onTriggered: startupAudio.start() }

    MouseArea { anchors.fill: parent }   // swallow touches during the intro

    // ---- Background (static) -----------------------------------------------
    Rectangle {
        anchors.fill: parent
        gradient: Gradient {
            GradientStop { position: 0.0; color: introRoot.bgTop }
            GradientStop { position: 1.0; color: introRoot.bgBottom }
        }
    }

    // ---- Violet bloom behind the V (painted once) --------------------------
    Canvas {
        id: bloom
        width: 900; height: 900
        x: introRoot.cx - width / 2; y: introRoot.cy - height / 2
        opacity: 0; scale: 0.5
        onPaint: {
            var c = getContext("2d"), r = width / 2
            var g = c.createRadialGradient(r, r, 0, r, r, r)
            g.addColorStop(0.00, "rgba(214,150,250,0.55)")
            g.addColorStop(0.18, "rgba(170,90,220,0.40)")
            g.addColorStop(0.45, "rgba(120,45,170,0.16)")
            g.addColorStop(1.00, "rgba(90,30,130,0)")
            c.fillStyle = g
            c.fillRect(0, 0, width, height)
        }
    }

    // ---- Wide violet band behind the wordmark (painted once) ---------------
    Canvas {
        id: band
        width: 1000; height: 300
        x: introRoot.cx - width / 2; y: introRoot.wordY - height / 2
        opacity: 0
        transform: Scale { id: bandScale; origin.x: band.width / 2; origin.y: band.height / 2; xScale: 0.15 }
        onPaint: {
            var c = getContext("2d")
            c.save()
            c.translate(width / 2, height / 2)
            c.scale(width / height, 1)
            var r = height / 2
            var g = c.createRadialGradient(0, 0, 0, 0, 0, r)
            g.addColorStop(0.0, "rgba(200,120,245,0.42)")
            g.addColorStop(0.5, "rgba(140,60,200,0.16)")
            g.addColorStop(1.0, "rgba(100,30,150,0)")
            c.fillStyle = g
            c.fillRect(-r, -r, 2 * r, 2 * r)
            c.restore()
        }
    }

    // ---- The Visteon V emblem (original two-piece mark, painted once) --------
    Canvas {
        id: emblem
        readonly property int pad: 44
        width: 250 + 2 * pad; height: 210 + 2 * pad
        x: introRoot.cx - width / 2
        y: introRoot.cy - height / 2
        opacity: 0; scale: 0.2
        function drawV(c) {
            c.beginPath()   // left thick diagonal arm
            c.moveTo(-125, -105); c.lineTo(-42, -105); c.lineTo(28, 25); c.lineTo(-10, 105)
            c.closePath(); c.fill()
            c.beginPath()   // right sharp wedge
            c.moveTo(42, -105); c.lineTo(125, -105); c.lineTo(42, 30)
            c.closePath(); c.fill()
        }
        onPaint: {
            var c = getContext("2d")
            c.clearRect(0, 0, width, height)
            c.save()
            c.translate(width / 2, height / 2)
            var g = c.createLinearGradient(-125, -105, 125, 105)
            g.addColorStop(0.00, introRoot.orangeDeep)
            g.addColorStop(0.40, introRoot.orange)
            g.addColorStop(0.55, introRoot.orangeLight)
            g.addColorStop(1.00, introRoot.orangeDeep)
            c.fillStyle = g
            c.shadowColor = introRoot.violetGlow        // violet outer glow
            c.shadowBlur = 34
            drawV(c)
            c.shadowColor = "rgba(255,170,70,0.65)"    // warm inner glow
            c.shadowBlur = 12
            drawV(c)
            c.restore()
        }
    }

    // ---- VISTEON wordmark: one pre-painted canvas per letter ----------------
    FontMetrics { id: fm; font.family: "DejaVu Sans"; font.bold: true; font.pixelSize: 84 }
    Item {
        id: word
        readonly property var letters: ["V", "I", "S", "T", "E", "O", "N"]
        readonly property int tracking: 18
        readonly property var widths: letters.map(function (l) { return Math.ceil(fm.advanceWidth(l)) })
        readonly property int total: {
            var s = 0
            for (var i = 0; i < widths.length; ++i) s += widths[i]
            return s + tracking * (widths.length - 1)
        }
        x: introRoot.cx - total / 2
        y: introRoot.wordY
        Repeater {
            model: word.letters.length
            delegate: Canvas {
                id: glyph
                required property int index
                readonly property int pad: 32
                readonly property real restY: -height / 2
                width: word.widths[index] + 2 * pad
                height: fm.height + 2 * pad
                x: {
                    var s = 0
                    for (var i = 0; i < index; ++i) s += word.widths[i] + word.tracking
                    return s - pad
                }
                y: restY + 18
                opacity: 0
                onPaint: {
                    var c = getContext("2d")
                    c.clearRect(0, 0, width, height)
                    c.font = "bold 84px 'DejaVu Sans'"
                    c.textAlign = "center"
                    c.textBaseline = "middle"
                    var g = c.createLinearGradient(0, pad, 0, height - pad)
                    g.addColorStop(0.0, introRoot.orangeLight)
                    g.addColorStop(0.55, introRoot.letterInk)
                    g.addColorStop(1.0, introRoot.orange)
                    c.fillStyle = g
                    c.shadowColor = introRoot.violetGlow
                    c.shadowBlur = 22
                    c.fillText(word.letters[index], width / 2, height / 2)
                    c.shadowColor = "rgba(255,180,90,0.6)"
                    c.shadowBlur = 8
                    c.fillText(word.letters[index], width / 2, height / 2)
                }
                // Each letter fades in and rises, staggered left to right.
                SequentialAnimation {
                    id: letterAnim
                    PauseAnimation { duration: 4300 + glyph.index * 190 }
                    ParallelAnimation {
                        OpacityAnimator { target: glyph; from: 0; to: 1; duration: 650; easing.type: Easing.OutCubic }
                        YAnimator { target: glyph; from: glyph.restY + 18; to: glyph.restY; duration: 750; easing.type: Easing.OutCubic }
                    }
                }
                Connections {
                    target: introRoot
                    function onStartTimeline() { letterAnim.start() }
                }
            }
        }
    }

    // ---- Orange underline (static gradient, drawn out by xScale) ------------
    Rectangle {
        id: underline
        width: word.total + 60; height: 3; radius: 1.5
        x: introRoot.cx - width / 2
        y: introRoot.wordY + fm.height * 0.55
        opacity: 0
        transform: Scale { id: lineScale; origin.x: underline.width / 2; xScale: 0 }
        gradient: Gradient {
            orientation: Gradient.Horizontal
            GradientStop { position: 0.0; color: "#00F59E0B" }
            GradientStop { position: 0.5; color: introRoot.orangeLight }
            GradientStop { position: 1.0; color: "#00F59E0B" }
        }
    }

    // ---- Timeline -------------------------------------------------------------
    property bool timelineStarted: false
    function begin() {
        if (timelineStarted) return
        timelineStarted = true
        startTimeline()
        timeline.start()
    }
    // startupAudio starts within 300 ms (it never waits for Bluetooth).
    Timer {
        interval: 20; repeat: true; running: !introRoot.timelineStarted
        onTriggered: if (startupAudio.running) introRoot.begin()
    }

    ParallelAnimation {
        id: timeline

        // 0.3 – 1.4 s: V pops (little overshoot) and fades in.
        // 3.2 – 4.8 s: V lifts above the word and shrinks.
        SequentialAnimation {
            PauseAnimation { duration: 300 }
            ParallelAnimation {
                OpacityAnimator { target: emblem; from: 0; to: 1; duration: 500; easing.type: Easing.OutQuad }
                ScaleAnimator { target: emblem; from: 0.2; to: 1.0; duration: 1100; easing.type: Easing.OutBack; easing.overshoot: 1.6 }
            }
            PauseAnimation { duration: 1800 }
            ParallelAnimation {
                ScaleAnimator { target: emblem; from: 1.0; to: 0.6; duration: 1600; easing.type: Easing.InOutCubic }
                YAnimator { target: emblem; from: introRoot.cy - emblem.height / 2; to: introRoot.emblemFinalY - emblem.height / 2; duration: 1600; easing.type: Easing.InOutCubic }
            }
        }

        // Violet bloom: opens with the V, then softens and follows it up.
        SequentialAnimation {
            PauseAnimation { duration: 400 }
            ParallelAnimation {
                OpacityAnimator { target: bloom; from: 0; to: 1; duration: 1600; easing.type: Easing.OutCubic }
                ScaleAnimator { target: bloom; from: 0.5; to: 1.0; duration: 2600; easing.type: Easing.OutCubic }
            }
            PauseAnimation { duration: 200 }
            ParallelAnimation {
                OpacityAnimator { target: bloom; from: 1; to: 0.55; duration: 1800; easing.type: Easing.InOutQuad }
                YAnimator { target: bloom; from: introRoot.cy - bloom.height / 2; to: introRoot.emblemFinalY - bloom.height / 2 + 40; duration: 1800; easing.type: Easing.InOutCubic }
            }
        }

        // 3.6 – 6.0 s: glow band spreads sideways behind the word.
        SequentialAnimation {
            PauseAnimation { duration: 3600 }
            ParallelAnimation {
                OpacityAnimator { target: band; from: 0; to: 1; duration: 900; easing.type: Easing.OutQuad }
                NumberAnimation { target: bandScale; property: "xScale"; from: 0.15; to: 1.0; duration: 2400; easing.type: Easing.OutCubic }
            }
        }

        // 6.6 – 7.6 s: underline draws out from the centre.
        SequentialAnimation {
            PauseAnimation { duration: 6600 }
            ParallelAnimation {
                OpacityAnimator { target: underline; from: 0; to: 1; duration: 400 }
                NumberAnimation { target: lineScale; property: "xScale"; from: 0; to: 1; duration: 1000; easing.type: Easing.OutCubic }
            }
        }

        // 10.6 – 11.63 s: after a 3 s hold on the full logo, fade into the cockpit.
        SequentialAnimation {
            PauseAnimation { duration: 10600 }
            OpacityAnimator { target: introRoot; from: 1; to: 0; duration: 1030; easing.type: Easing.InOutQuad }
            ScriptAction { script: { introRoot.visible = false; introRoot.finished() } }
        }
    }
}
