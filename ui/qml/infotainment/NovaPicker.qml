import QtQuick

Row {
    id: picker
    property int selected: 0
    signal chosen(int skin)
    spacing: 12
    height: 144
    Repeater {
        model: 3
        Rectangle {
            required property int index
            objectName: "faceOption"+index
            width: (picker.width-24)/3; height: picker.height; radius: 20
            readonly property bool picked: index===picker.selected
            color: picked ? Qt.tint(Theme.panelSolid,Qt.rgba(avatar.tint.r,avatar.tint.g,avatar.tint.b,.14)) : Theme.card
            border.color: picked ? avatar.tint : Theme.overlayBorder
            border.width: picked ? 2 : 1
            Accessible.role: Accessible.RadioButton
            Accessible.name: ["Cyan face","Amber face","Pink face"][index]
            Accessible.checked: picked
            Accessible.onPressAction: picker.chosen(index)
            NovaFace {
                id: avatar
                anchors.centerIn: parent
                width: 106; height: width; skin: parent.index
            }
            CockpitIcon {
                anchors.right: parent.right; anchors.rightMargin: 15; y: 14
                width: 20; height: 20; kind: "check"; ink: avatar.tint
                visible: parent.picked
            }
            MouseArea { anchors.fill: parent; onClicked: picker.chosen(parent.index) }
        }
    }
}
