import QtQuick

// Incoming / ongoing call banner shown over every page except Phone.
// Same rules as the Pi call-screen patch: only shown for a real call in the
// backend telephony snapshot; buttons send ANSWER/REJECT/HANGUP for that call.
Rectangle {
    id: banner
    required property var controller
    property bool suppressed: false     // true while the Phone page is open
    signal openPhone()

    readonly property var phone: controller.telephony || ({})
    readonly property var call: phone.active_call || ({})
    readonly property string callPath: call.path || ""
    readonly property string stateName: call.state || ""
    readonly property bool ringing: stateName === "incoming" || stateName === "waiting"
    readonly property bool live: controller.backendConnected && !!phone.available && !!phone.has_active_call
        && callPath.length > 0 && (ringing || ["active", "held", "dialing", "alerting"].indexOf(stateName) >= 0)

    function caller(entry) {
        return entry.name && entry.name !== "Unknown" ? entry.name : (entry.number || "Unknown caller")
    }
    function duration(seconds) {
        const s = Math.max(0, Math.floor(seconds || 0))
        return Math.floor(s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60)
    }

    visible: live && !suppressed
    width: callRow.width + 28
    height: 68
    radius: 34
    color: Theme.overlay
    border.width: 1; border.color: ringing ? Theme.accentGold : Theme.overlayBorder

    Timer { id: retryDelay; interval: 5000 }
    onStateNameChanged: retryDelay.stop()
    onCallPathChanged: retryDelay.stop()

    MouseArea { anchors.fill: parent; onClicked: banner.openPhone() }
    Row {
        id: callRow
        anchors.centerIn: parent
        spacing: 12
        Rectangle {
            width: 44; height: 44; radius: 22; anchors.verticalCenter: parent.verticalCenter
            color: banner.ringing ? Theme.answerFill : Theme.card
            CockpitIcon { anchors.centerIn: parent; width: 22; height: 22; kind: "call"; ink: Theme.textPrimary }
        }
        Column {
            width: 230; anchors.verticalCenter: parent.verticalCenter; spacing: 2
            Text { width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText
                text: banner.caller(banner.call); color: Theme.textPrimary; font.pixelSize: 17; font.weight: Font.DemiBold }
            Text { width: parent.width; elide: Text.ElideRight
                text: retryDelay.running ? "Waiting for phone…" : banner.ringing ? "Incoming call"
                    : (({ dialing: "Dialing", alerting: "Ringing", active: "On call", held: "On hold" })[banner.stateName] || banner.stateName)
                      + (banner.stateName === "active" ? " · " + banner.duration(banner.call.duration_s) : "")
                color: banner.ringing ? Theme.accentGold : Theme.textSecondary; font.pixelSize: 12 }
        }
        Repeater {
            model: banner.ringing ? [{ label: "Answer", action: "ANSWER_CALL" }, { label: "Reject", action: "REJECT_CALL" }]
                                  : [{ label: "End", action: "HANGUP_CALL" },
                                     { label: banner.phone.audio_mode === "handsfree" ? "Phone" : "Hands-free", action: "AUDIO_MODE" }]
            delegate: Rectangle {
                required property var modelData
                readonly property bool modeButton: modelData.action === "AUDIO_MODE"
                // Hands-free needs the USB microphone; switching back to phone is always allowed.
                readonly property bool allowed: modeButton ? (!!banner.phone.mic_available || banner.phone.audio_mode === "handsfree")
                                                           : !retryDelay.running
                width: modeButton ? 140 : 104; height: 48; radius: 24; anchors.verticalCenter: parent.verticalCenter
                color: modeButton ? Theme.buttonFill : (modelData.action === "ANSWER_CALL" ? Theme.answerFill : Theme.rejectFill)
                opacity: !allowed ? 0.45 : (tap.pressed ? 0.8 : 1)
                Row {
                    anchors.centerIn: parent; spacing: 6
                    CockpitIcon { visible: parent.parent.modeButton; width: 16; height: 16; glow: 0; kind: "mic"; ink: "#FFFFFF"; anchors.verticalCenter: parent.verticalCenter }
                    Text { text: modelData.label; color: "#FFFFFF"; font.pixelSize: 15; font.weight: Font.DemiBold; anchors.verticalCenter: parent.verticalCenter }
                }
                MouseArea {
                    id: tap
                    anchors.fill: parent
                    enabled: parent.allowed
                    onClicked: {
                        if (parent.modeButton) {
                            banner.controller.setCallAudioMode(banner.phone.audio_mode === "handsfree" ? "phone" : "handsfree")
                        } else {
                            retryDelay.start()
                            banner.controller.requestCallAction(banner.callPath, modelData.action)
                        }
                    }
                }
            }
        }
    }
}
