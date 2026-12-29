import QtQuick

// One segment of the bottom tab bar (Warm Cabin layout).
Rectangle {
    id: tab
    required property string caption
    required property string symbol
    property bool selected: false
    signal activated()
    height: 52
    radius: 12
    color: selected ? Theme.tabSelected : (touch.pressed ? Theme.buttonPressed : "transparent")
    border.width: selected ? 1 : 0
    border.color: Theme.tabSelectedBorder
    // Icon only (no caption text); the caption stays for accessibility.
    Accessible.name: tab.caption
    CockpitIcon {
        anchors.centerIn: parent
        width: 26; height: 26
        kind: tab.symbol
        ink: tab.selected ? Theme.accentGold : Theme.icon
    }
    MouseArea { id: touch; anchors.fill: parent; onClicked: tab.activated() }
}
