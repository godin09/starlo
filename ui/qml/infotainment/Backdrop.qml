import QtQuick

// Full-screen background behind every page (Settings > Background).
// Panels are glass (Theme.seeThrough lowers their opacity), so the choice
// shows on every page. Kept light for the Pi: static images and gradients,
// one moving texture (silk) only while music plays.
Item {
    id: backdrop
    Loader {
        anchors.fill: parent
        active: backdrop.mode === "starlo"
        sourceComponent: Rectangle {
            gradient: Gradient {
                GradientStop { position: 0; color: "#0b1937" }
                GradientStop { position: .63; color: "#362356" }
                GradientStop { position: 1; color: "#8a483f" }
            }
            Repeater {
                model: 42
                Rectangle {
                    x: (index*173%997)/1000*parent.width; y: (index*317%991)/1000*parent.height
                    width: index%5===0 ? 4 : 2; height: width; rotation: 45
                    color: index%3 ? "#fff3bf" : "#a7eaff"; opacity:.5
                    SequentialAnimation on opacity {
                        running: index%5===0 && parent.visible; loops: Animation.Infinite
                        NumberAnimation { to: .9; duration: 1700+index*30 }
                        NumberAnimation { to: .25; duration: 2000+index*20 }
                    }
                }
            }
        }
    }
    required property var controller
    readonly property var media: (controller.bluetoothStatus || {}).media || ({})
    readonly property bool mediaReady: controller.backendConnected && !!media.available
    readonly property string art: mediaReady ? (media.artwork_url || "") : ""
    readonly property bool playing: mediaReady &&
        (media.playing === true || String(media.playback || "").toLowerCase() === "playing")
    readonly property string mode: Theme.backdrop
    // How much of the theme colour lies over pictures, for readable text.
    readonly property real veil: Theme.dark ? 0.5 : 0.3

    // Aurora: violet sky into teal.
    Rectangle {
        anchors.fill: parent
        visible: backdrop.mode === "aurora"
        gradient: Gradient {
            GradientStop { position: 0.0; color: Theme.dark ? "#24154A" : "#3B1A6E" }
            GradientStop { position: 0.55; color: Theme.dark ? "#4A2170" : "#8A2A78" }
            GradientStop { position: 1.0; color: Theme.dark ? "#13625E" : "#1F8A7E" }
        }
        Rectangle {
            anchors.fill: parent
            gradient: Gradient {
                orientation: Gradient.Horizontal
                GradientStop { position: 0.0; color: "#00000000" }
                GradientStop { position: 1.0; color: Theme.dark ? "#5522114A" : "#5574C6E8" }
            }
        }
    }

    // Sunset: wine into amber.
    Rectangle {
        anchors.fill: parent
        visible: backdrop.mode === "sunset"
        gradient: Gradient {
            GradientStop { position: 0.0; color: Theme.dark ? "#1E1634" : "#4A1240" }
            GradientStop { position: 0.6; color: Theme.dark ? "#5A1E3C" : "#B23A52" }
            GradientStop { position: 1.0; color: Theme.dark ? "#8A4A2A" : "#F2A65A" }
        }
    }

    // Now playing cover / own picture, under a theme-coloured veil.
    // Album cover: the phone's art for whatever song plays is decoded tiny
    // (24 px) and stretched, so it becomes a soft wash of that cover's colours
    // instead of a blown-up picture. When the song changes the new wash fades
    // in over the old one. No art (no phone, or a song without a cover):
    // the Aurora gradient shows instead.
    // Only "album" ever shows cover art; every other background looks the
    // same whatever song plays.
    readonly property bool usesPhoto: mode === "album" || mode === "picture"
    readonly property string photoSource: mode === "picture" ? Theme.backdropImage : art
    readonly property bool albumMissing: mode === "album" && (art === "" || photo.status === Image.Error)
    readonly property int photoSize: mode === "album" ? 24 : 1024   // 1024: decode at screen size, not camera size

    Rectangle {   // album fallback, same look as Aurora
        anchors.fill: parent
        visible: backdrop.albumMissing
        gradient: Gradient {
            GradientStop { position: 0.0; color: Theme.dark ? "#24154A" : "#3B1A6E" }
            GradientStop { position: 0.55; color: Theme.dark ? "#4A2170" : "#8A2A78" }
            GradientStop { position: 1.0; color: Theme.dark ? "#13625E" : "#1F8A7E" }
        }
    }
    Image {   // previous picture, kept while the next one loads and fades in
        id: previous
        anchors.fill: parent
        visible: backdrop.mode === "album" && !backdrop.albumMissing
        fillMode: Image.PreserveAspectCrop
        asynchronous: true; smooth: true
        sourceSize: Qt.size(backdrop.photoSize, backdrop.photoSize)
        opacity: status === Image.Ready ? 1 : 0
    }
    Image {
        id: photo
        anchors.fill: parent
        visible: backdrop.usesPhoto
        source: backdrop.usesPhoto ? backdrop.photoSource : ""
        fillMode: Image.PreserveAspectCrop
        asynchronous: true; smooth: true
        sourceSize: Qt.size(backdrop.photoSize, backdrop.photoSize)
        opacity: status === Image.Ready ? 1 : 0
        Behavior on opacity { NumberAnimation { duration: 500 } }
        onStatusChanged: if (status === Image.Ready) handOver.restart()
    }
    Timer { id: handOver; interval: 550; onTriggered: previous.source = photo.source }
    onModeChanged: previous.source = ""
    Rectangle {
        anchors.fill: parent
        visible: backdrop.usesPhoto && !backdrop.albumMissing
        color: Theme.bg
        opacity: backdrop.mode === "album" ? (Theme.dark ? 0.55 : 0.4) : backdrop.veil
    }

    // Silk ribbon (the Media page look), drifting while music plays.
    Item {
        id: ribbon
        visible: backdrop.mode === "silk"
        width: parent.width * 1.13; height: parent.height * 0.55
        y: parent.height * 0.42
        opacity: Theme.dark ? 0.7 : 0.6
        SequentialAnimation on x {
            running: ribbon.visible && backdrop.playing
            loops: Animation.Infinite
            NumberAnimation { to: -backdrop.width * 0.125; duration: 7200; easing.type: Easing.InOutSine }
            NumberAnimation { to: 0; duration: 7200; easing.type: Easing.InOutSine }
        }
        Image { anchors.fill: parent; source: "silk.png"; fillMode: Image.Stretch; smooth: true }
    }
}
