import QtQuick

// Speaker volume row used on Home and Media:
//   [mute] [−] ──────●────── [+]  42%
// Data:     bluetoothStatus.volume (available, busy, percent, muted).
// Commands: SET_SPEAKER_VOLUME {percent} (−/+ step 5, slider on release)
//           SET_SPEAKER_MUTE {muted}
Item {
    id: vol
    required property var controller
    property var audio: ({})
    property bool compact: false
    readonly property int step: 5

    readonly property bool available: controller.backendConnected && !!audio.available
    readonly property bool enabledControls: available && !audio.busy
    readonly property int percent: available && isFinite(Number(audio.percent))
        ? Math.max(0, Math.min(100, Math.round(Number(audio.percent)))) : 0
    readonly property bool muted: available && !!audio.muted
    property bool dragging: sliderTouch.pressed
    property int dragValue: percent
    readonly property int shownValue: dragging ? dragValue : percent
    readonly property int buttonSize: compact ? 36 : 50

    implicitHeight: buttonSize
    opacity: available ? 1 : 0.45

    function setTo(v) { controller.setSpeakerVolume(Math.max(0, Math.min(100, v))) }

    component RoundButton: Rectangle {
        id: rb
        property string kind
        property color ink: Theme.icon
        property bool highlighted: false
        signal clicked()
        width: vol.buttonSize; height: width; radius: vol.compact ? 10 : 12
        color: area.pressed ? Theme.buttonPressed : highlighted ? Theme.card : (vol.compact ? "transparent" : Theme.buttonFill)
        border.width: highlighted ? 1 : 0; border.color: Theme.overlayBorder
        CockpitIcon { anchors.centerIn: parent; width: vol.compact ? 18 : 24; height: width; kind: rb.kind; ink: rb.ink }
        MouseArea { id: area; anchors.fill: parent; enabled: vol.enabledControls; onClicked: rb.clicked() }
    }

    RoundButton {
        id: muteButton
        anchors.left: parent.left; anchors.verticalCenter: parent.verticalCenter
        kind: vol.muted ? "mute" : "volume"
        ink: vol.muted ? Theme.stateWarning : Theme.icon
        highlighted: vol.muted
        onClicked: vol.controller.setSpeakerMute(!vol.muted)
    }
    RoundButton {
        id: downButton
        anchors.left: muteButton.right; anchors.leftMargin: vol.compact ? 2 : 10
        anchors.verticalCenter: parent.verticalCenter
        kind: "minus"
        onClicked: vol.setTo(vol.percent - vol.step)
    }
    Text {
        id: percentText
        anchors.right: parent.right; anchors.verticalCenter: parent.verticalCenter
        width: vol.compact ? 36 : 56; horizontalAlignment: Text.AlignRight
        text: !vol.available ? "" : vol.muted ? "Mute" : vol.shownValue + "%"
        color: Theme.textPrimary; font.pixelSize: vol.compact ? 12 : 17
        font.family: Theme.fontNumeric
    }
    RoundButton {
        id: upButton
        anchors.right: percentText.left; anchors.rightMargin: vol.compact ? 4 : 10
        anchors.verticalCenter: parent.verticalCenter
        kind: "plus"
        onClicked: vol.setTo(vol.percent + vol.step)
    }
    Item {
        id: slider
        anchors.left: downButton.right; anchors.leftMargin: vol.compact ? 6 : 14
        anchors.right: upButton.left; anchors.rightMargin: vol.compact ? 6 : 14
        height: parent.height
        Rectangle {
            id: groove
            anchors.verticalCenter: parent.verticalCenter
            width: parent.width; height: vol.compact ? 4 : 6; radius: height / 2; color: Theme.track
            Rectangle {
                height: parent.height; radius: parent.radius
                width: parent.width * vol.shownValue / 100
                color: vol.muted ? Theme.textMuted : Theme.accentGold
            }
        }
        Rectangle {
            width: vol.compact ? 14 : 18; height: width; radius: width / 2
            visible: vol.available
            anchors.verticalCenter: parent.verticalCenter
            x: groove.width * vol.shownValue / 100 - width / 2
            color: Theme.textPrimary
        }
        MouseArea {
            id: sliderTouch
            anchors.fill: parent
            enabled: vol.enabledControls
            preventStealing: true
            function valueAt(px) { return Math.round(Math.max(0, Math.min(1, px / width)) * 100) }
            onPressed: (mouse) => vol.dragValue = valueAt(mouse.x)
            onPositionChanged: (mouse) => vol.dragValue = valueAt(mouse.x)
            // One command per gesture; the backend stays authoritative.
            onReleased: (mouse) => vol.setTo(valueAt(mouse.x))
        }
    }
}
