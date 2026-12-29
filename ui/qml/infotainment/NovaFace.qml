import QtQuick

// Nova assistant face (teammate's Orbit / Pixel / Bloom designs).
//   skin    0 Orbit (cyan), 1 Pixel (amber, square ears), 2 Bloom (pink, round ears)
//   active  listening / answering: pulse ring, tall eyes, talking mouth, quicker bob
//   lively  idle life for the big bottom-bar bot: head tilt, bob, glance and blink
// Plain Rectangles moved by Animators (render thread): nothing is repainted per frame.
Item {
    id: face
    property int skin: 0
    property string mood: "calm"
    property bool active: false
    property bool lively: false
    readonly property color tint: ["#68eeff", "#ffc678", "#f198c7"][skin]
    readonly property bool animate: visible && (lively || active)
    implicitWidth: 64
    implicitHeight: 64

    Item {
        anchors.centerIn: parent
        width: 100; height: 100
        scale: Math.min(face.width, face.height) / 100

        // Pulse ring while listening.
        Rectangle {
            anchors.centerIn: parent
            width: 99; height: width; radius: 50
            color: "transparent"; border.color: face.tint; border.width: 3
            opacity: face.active ? 0.8 : 0
            SequentialAnimation on scale {
                running: face.visible && face.active; loops: Animation.Infinite
                NumberAnimation { from: 0.87; to: 1; duration: 560 }
                NumberAnimation { to: 0.87; duration: 560 }
            }
        }

        // Bobbing body (y) carrying the tilting head (rotation).
        Item {
            id: bob
            width: 100; height: 100
            SequentialAnimation {
                running: face.animate; loops: Animation.Infinite
                alwaysRunToEnd: true
                YAnimator { target: bob; from: 0; to: face.active ? -5 : -3; duration: face.active ? 320 : 1300; easing.type: Easing.InOutSine }
                YAnimator { target: bob; to: 0; duration: face.active ? 320 : 1300; easing.type: Easing.InOutSine }
            }

            Item {
                id: head
                anchors.fill: parent
                transformOrigin: Item.Bottom
                SequentialAnimation {
                    running: face.animate; loops: Animation.Infinite
                    alwaysRunToEnd: true
                    RotationAnimator { target: head; from: 0; to: -9; duration: 700; easing.type: Easing.InOutSine }
                    RotationAnimator { target: head; to: 7; duration: 1100; easing.type: Easing.InOutSine }
                    RotationAnimator { target: head; to: 0; duration: 700; easing.type: Easing.InOutSine }
                    PauseAnimation { duration: face.active ? 200 : 1600 }
                    RotationAnimator { target: head; to: 5; duration: 260; easing.type: Easing.OutQuad }
                    RotationAnimator { target: head; to: -4; duration: 260; easing.type: Easing.InOutQuad }
                    RotationAnimator { target: head; to: 0; duration: 300; easing.type: Easing.OutBack }
                    PauseAnimation { duration: face.active ? 200 : 1400 }
                }

                // Ears (Pixel, Bloom)
                Repeater {
                    model: 2
                    Rectangle {
                        required property int index
                        visible: face.skin !== 0
                        x: index ? 66 : 10; y: face.skin === 1 ? 9 : 22
                        width: 24; height: face.skin === 1 ? 34 : 22; radius: face.skin === 1 ? 6 : 12
                        rotation: index ? 14 : -14; color: face.tint
                    }
                }
                Rectangle {
                    anchors.centerIn: parent
                    width: 84; height: face.skin === 0 ? 84 : 66
                    radius: face.skin === 1 ? 22 : 45
                    border.color: "#baffffff"; border.width: 2
                    gradient: Gradient {
                        GradientStop { position: 0; color: "white" }
                        GradientStop { position: 0.32; color: face.tint }
                        GradientStop { position: 1; color: Qt.darker(face.tint, 2.3) }
                    }
                    // Visor
                    Rectangle {
                        anchors.centerIn: parent
                        width: 70; height: 46; radius: 23; color: "#17182a"
                        // Eyes: blink (yScale) and glance left/right (x).
                        Item {
                            id: eyes
                            width: parent.width; height: parent.height
                            SequentialAnimation {
                                running: face.visible && face.lively && !face.active; loops: Animation.Infinite
                                alwaysRunToEnd: true
                                PauseAnimation { duration: 2600 }
                                XAnimator { target: eyes; from: 0; to: -6; duration: 180; easing.type: Easing.OutQuad }
                                PauseAnimation { duration: 700 }
                                XAnimator { target: eyes; to: 6; duration: 260; easing.type: Easing.InOutQuad }
                                PauseAnimation { duration: 700 }
                                XAnimator { target: eyes; to: 0; duration: 180; easing.type: Easing.OutQuad }
                            }
                            Row {
                                anchors.centerIn: parent; anchors.verticalCenterOffset: -2
                                spacing: 16
                                Repeater {
                                    model: 2
                                    Rectangle {
                                        width: face.skin === 2 ? 15 : 10; height: face.active ? 23 : face.mood==="joy" ? 9 : face.mood==="care" ? 14 : 17
                                        radius: 7; color: face.tint; rotation: face.skin === 2 ? 45 : 0
                                    }
                                }
                                transform: Scale {
                                    origin.y: 9
                                    SequentialAnimation on yScale {
                                        running: face.visible; loops: Animation.Infinite
                                        PauseAnimation { duration: 3400 }
                                        NumberAnimation { to: 0.1; duration: 85 }
                                        NumberAnimation { to: 1; duration: 110 }
                                        PauseAnimation { duration: face.lively ? 260 : 0 }
                                        NumberAnimation { to: face.lively ? 0.1 : 1; duration: face.lively ? 85 : 0 }
                                        NumberAnimation { to: 1; duration: face.lively ? 110 : 0 }
                                    }
                                }
                            }
                        }
                        // Mouth: a small line idle, talks while active.
                        Rectangle {
                            anchors.horizontalCenter: parent.horizontalCenter
                            y: 34; width: face.mood==="joy" ? 17 : 10; height: face.mood==="joy" ? 7 : 4; radius: 2; color: "white"
                            transformOrigin: Item.Top
                            scale: 1
                            SequentialAnimation on scale {
                                running: face.visible && face.active; loops: Animation.Infinite
                                NumberAnimation { to: 2.0; duration: 140 }
                                NumberAnimation { to: 0.8; duration: 120 }
                                NumberAnimation { to: 1.6; duration: 160 }
                                NumberAnimation { to: 1.0; duration: 140 }
                            }
                        }
                    }
                }
            }
        }
    }
}
