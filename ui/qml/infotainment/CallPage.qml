import QtQuick

// Phone (hands-free calls) page. Data: ClusterController.telephony, the
// backend "telephony" snapshot (available, mic_available, audio_mode, status,
// has_active_call, active_call{path,number,name,state,direction,duration_s},
// recent_calls[]). Commands: requestCallAction(path, ANSWER_CALL |
// REJECT_CALL | HANGUP_CALL) and setCallAudioMode("phone" | "handsfree").
// Dial / contacts (this project): ClusterController.dialNumber(number, target) and
// the contactBook context object, via the Keypad / Contacts / Recent tabs on the right.
Item {
    id: page
    required property var controller

    readonly property var tel: controller.telephony || ({})
    readonly property bool available: controller.backendConnected && !!tel.available
    readonly property var call: tel.active_call || ({})
    readonly property string callPath: call.path || ""
    readonly property string stateName: call.state || ""
    readonly property bool hasCall: available && !!tel.has_active_call && callPath.length > 0
    readonly property bool ringing: hasCall && (stateName === "incoming" || stateName === "waiting")
    readonly property bool ongoing: hasCall && ["active", "held", "dialing", "alerting"].indexOf(stateName) >= 0
    readonly property bool handsfree: tel.audio_mode === "handsfree"

    function caller(entry) {
        return entry && entry.name && entry.name !== "Unknown" ? entry.name : ((entry && entry.number) || "Unknown caller")
    }
    function duration(seconds) {
        const s = Math.max(0, Math.floor(seconds || 0))
        return Math.floor(s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60)
    }
    function stateText(st) {
        return ({ incoming: "Incoming call", waiting: "Call waiting", dialing: "Dialing", alerting: "Ringing",
                  active: "On call", held: "On hold" })[st] || st
    }

    // Brief lock after Answer/Reject/End so a double tap cannot send twice.
    Timer { id: retryDelay; interval: 5000 }
    onStateNameChanged: retryDelay.stop()
    onCallPathChanged: retryDelay.stop()

    // ---- Dialer / contacts state (right panel) ---------------------------
    property string rightTab: "recent"            // recent | contacts | keypad
    property string digits: ""
    readonly property string dialTarget: tel.dial_target || ""
    onDialTargetChanged: digits = ""
    property string contactPhone: rightTab === "contacts" && page.visible && controller.backendConnected ? dialTarget : ""
    onContactPhoneChanged: contactBook.load(contactPhone)
    Timer { id: dialDelay; interval: 1500 }
    readonly property bool canDial: controller.backendConnected && dialTarget.length > 0
        && !tel.has_active_call && !tel.dial_pending && !dialDelay.running
    function dial(number, target) {
        dialDelay.start()
        controller.dialNumber(number, target)
    }

    // ================= Left: status + current call =======================
    GlassPanel {
        id: callCard
        width: Math.round(parent.width * 0.48)
        height: parent.height

        Text { x: 20; y: 18; text: "PHONE"; color: Theme.label; font.pixelSize: 11; font.letterSpacing: Theme.captionSpacing }
        Row {
            anchors.right: parent.right; anchors.rightMargin: 20; y: 16; spacing: 7
            Rectangle { width: 8; height: 8; radius: 4; anchors.verticalCenter: parent.verticalCenter
                color: page.available ? Theme.stateOk : Theme.textMuted }
            Text { text: page.available ? "CALLS READY" : "UNAVAILABLE"; font.pixelSize: 11; font.letterSpacing: Theme.captionSpacing
                color: page.available ? Theme.stateOk : Theme.textSecondary }
        }

        // ---- Current call -------------------------------------------------
        Column {
            id: callInfo
            x: 20; y: 56; width: parent.width - 40
            spacing: 8
            Rectangle {
                width: 72; height: 72; radius: 36
                color: page.ringing ? Theme.answerFill : Theme.card
                border.width: 1; border.color: Theme.overlayBorder
                anchors.horizontalCenter: parent.horizontalCenter
                CockpitIcon { anchors.centerIn: parent; width: 32; height: 32; kind: "call"
                    ink: page.hasCall ? Theme.textPrimary : Theme.textMuted }
            }
            Text {
                width: parent.width; horizontalAlignment: Text.AlignHCenter; elide: Text.ElideRight; textFormat: Text.PlainText
                text: page.hasCall ? page.caller(page.call) : "No active call"
                color: Theme.textPrimary; font.pixelSize: 24; font.weight: Font.DemiBold
            }
            Text {
                width: parent.width; horizontalAlignment: Text.AlignHCenter; elide: Text.ElideRight; textFormat: Text.PlainText
                visible: page.hasCall && !!page.call.name && page.call.name !== "Unknown" && !!page.call.number
                text: page.call.number || ""
                color: Theme.textSecondary; font.pixelSize: 14
            }
            Text {
                width: parent.width; horizontalAlignment: Text.AlignHCenter; wrapMode: Text.WordWrap
                text: retryDelay.running ? "Waiting for phone…"
                    : page.hasCall ? page.stateText(page.stateName) + (page.stateName === "active" || page.stateName === "held" ? " · " + page.duration(page.call.duration_s) : "")
                    : !page.controller.backendConnected ? "Backend offline"
                    : !page.tel.available ? (page.tel.status || "Telephony service unavailable")
                    : "Incoming calls from your phone appear here."
                color: page.ringing ? Theme.accentGold : Theme.textSecondary; font.pixelSize: 14
            }
        }

        // ---- Call buttons -------------------------------------------------
        Row {
            anchors.horizontalCenter: parent.horizontalCenter
            y: callInfo.y + callInfo.height + 18
            spacing: 18
            visible: page.ringing || page.ongoing
            Repeater {
                model: page.ringing ? [{ label: "Answer", action: "ANSWER_CALL", icon: "call" },
                                       { label: "Reject", action: "REJECT_CALL", icon: "callEnd" }]
                                    : [{ label: "End call", action: "HANGUP_CALL", icon: "callEnd" }]
                delegate: Rectangle {
                    required property var modelData
                    width: 150; height: 56; radius: 28
                    color: modelData.action === "ANSWER_CALL" ? Theme.answerFill : Theme.rejectFill
                    opacity: retryDelay.running ? 0.5 : (tap.pressed ? 0.8 : 1)
                    Row {
                        anchors.centerIn: parent; spacing: 10
                        CockpitIcon { width: 22; height: 22; kind: modelData.icon; ink: "#FFFFFF"; glow: 0; anchors.verticalCenter: parent.verticalCenter }
                        Text { text: modelData.label; color: "#FFFFFF"; font.pixelSize: 16; font.weight: Font.DemiBold; anchors.verticalCenter: parent.verticalCenter }
                    }
                    MouseArea {
                        id: tap
                        anchors.fill: parent
                        enabled: !retryDelay.running
                        onClicked: {
                            retryDelay.start()
                            page.controller.requestCallAction(page.callPath, modelData.action)
                        }
                    }
                }
            }
        }

        // ---- Call audio: phone or cluster hands-free ----------------------
        Item {
            x: 20; width: parent.width - 40; height: 92
            anchors.bottom: parent.bottom; anchors.bottomMargin: 16
            Text { text: "CALL AUDIO"; color: Theme.label; font.pixelSize: 11; font.letterSpacing: Theme.captionSpacing }
            Rectangle {
                id: modeSwitch
                y: 22; width: parent.width; height: 48; radius: 24
                color: Theme.card; border.width: 1; border.color: Theme.overlayBorder
                opacity: page.available ? 1 : 0.45
                Rectangle {
                    width: parent.width / 2 - 4; height: parent.height - 8; radius: height / 2
                    x: page.handsfree ? parent.width / 2 : 4; y: 4
                    color: Theme.tabSelected; border.width: 1; border.color: Theme.tabSelectedBorder
                }
                Repeater {
                    model: [{ label: "Phone", mode: "phone", icon: "phone" }, { label: "Hands-free mic", mode: "handsfree", icon: "mic" }]
                    delegate: Item {
                        required property var modelData
                        required property int index
                        x: index * modeSwitch.width / 2; width: modeSwitch.width / 2; height: modeSwitch.height
                        readonly property bool allowed: page.available && (modelData.mode === "phone" || !!page.tel.mic_available)
                        opacity: allowed ? 1 : 0.45
                        Row {
                            anchors.centerIn: parent; spacing: 8
                            CockpitIcon { width: 18; height: 18; kind: modelData.icon; anchors.verticalCenter: parent.verticalCenter
                                ink: (page.tel.audio_mode || "phone") === modelData.mode ? Theme.accentGold : Theme.icon }
                            Text { text: modelData.label; color: Theme.textPrimary; font.pixelSize: 14; anchors.verticalCenter: parent.verticalCenter }
                        }
                        MouseArea { anchors.fill: parent; enabled: parent.allowed; onClicked: page.controller.setCallAudioMode(modelData.mode) }
                    }
                }
            }
            Text {
                y: 76; width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText
                text: !page.available ? "Connect your phone for hands-free calls"
                    : !page.tel.mic_available ? "No USB microphone · hands-free unavailable"
                    : (page.tel.status || "")
                color: Theme.textMuted; font.pixelSize: 11
            }
        }
    }

    // ================= Right: recent calls / contacts / keypad ============
    GlassPanel {
        id: rightPanel
        x: callCard.width + Theme.gap
        width: parent.width - x
        height: parent.height

        // Segmented tab switch
        Rectangle {
            id: tabSwitch
            x: 14; y: 10; width: 3 * 104 + 8; height: 44; radius: 22
            color: Theme.card; border.width: 1; border.color: Theme.overlayBorder
            Repeater {
                model: [{ label: "Recent", tab: "recent" }, { label: "Contacts", tab: "contacts" }, { label: "Keypad", tab: "keypad" }]
                delegate: Rectangle {
                    required property var modelData
                    required property int index
                    x: 4 + index * 104; y: 4; width: 104; height: 36; radius: 18
                    color: page.rightTab === modelData.tab ? Theme.tabSelected : "transparent"
                    border.width: page.rightTab === modelData.tab ? 1 : 0; border.color: Theme.tabSelectedBorder
                    Text { anchors.centerIn: parent; text: modelData.label; font.pixelSize: 14
                        color: Theme.textPrimary; font.weight: page.rightTab === modelData.tab ? Font.DemiBold : Font.Normal }
                    MouseArea { anchors.fill: parent; anchors.margins: -2; onClicked: page.rightTab = modelData.tab }
                }
            }
        }
        // Contacts refresh (only while a phone is selected)
        Rectangle {
            visible: page.rightTab === "contacts" && page.contactPhone.length > 0
            anchors.right: parent.right; anchors.rightMargin: 14; y: 10
            width: 96; height: 44; radius: 22
            color: refreshTouch.pressed ? Theme.buttonPressed : Theme.buttonFill
            Text { anchors.centerIn: parent; text: "Refresh"; color: Theme.textPrimary; font.pixelSize: 14 }
            MouseArea { id: refreshTouch; anchors.fill: parent; enabled: contactBook.status !== "Loading contacts…"; onClicked: contactBook.load(page.contactPhone) }
        }
        Text {
            visible: page.rightTab === "recent"
            anchors.right: parent.right; anchors.rightMargin: 20; y: 24
            text: "This session only"; color: Theme.textMuted; font.pixelSize: 11
        }

        // ---------------- Recent calls (tap to call back) ----------------
        Item {
            visible: page.rightTab === "recent"
            x: 0; y: 60; width: parent.width; height: parent.height - y
            ListView {
                id: recentList
                x: 12; y: 0; width: parent.width - 24; height: parent.height - 12
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                model: page.available ? (page.tel.recent_calls || []) : []
                delegate: Item {
                    required property var modelData
                    width: recentList.width; height: 58
                    readonly property bool missed: modelData.outcome === "missed" || modelData.outcome === "rejected" || modelData.outcome === "unanswered"
                    readonly property bool redialable: page.canDial && !!modelData.number && modelData.number !== "Unknown"
                    Rectangle { anchors.bottom: parent.bottom; x: 8; width: parent.width - 16; height: 1; color: Theme.panelBorder }
                    Rectangle {
                        x: 8; width: 38; height: 38; radius: 19; anchors.verticalCenter: parent.verticalCenter
                        color: "transparent"; border.width: 1; border.color: Theme.overlayBorder
                        CockpitIcon { anchors.centerIn: parent; width: 18; height: 18; kind: "call"
                            ink: parent.parent.missed ? Theme.stateError : Theme.icon }
                    }
                    Column {
                        x: 58; width: parent.width - 58 - 90; anchors.verticalCenter: parent.verticalCenter; spacing: 3
                        Text { width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText; text: page.caller(modelData)
                            color: parent.parent.missed ? Theme.stateError : Theme.textPrimary; font.pixelSize: 15 }
                        Text { width: parent.width; elide: Text.ElideRight; textFormat: Text.PlainText
                            text: (modelData.direction === "outgoing" ? "Outgoing · " : "Incoming · ") + (modelData.outcome || "")
                                + (modelData.duration_s > 0 ? " · " + page.duration(modelData.duration_s) : "")
                            color: Theme.textSecondary; font.pixelSize: 12 }
                    }
                    Text {
                        anchors.right: parent.right; anchors.rightMargin: 10; anchors.verticalCenter: parent.verticalCenter
                        text: modelData.timestamp_ms > 0 ? Qt.formatTime(new Date(modelData.timestamp_ms), "hh:mm") : ""
                        color: Theme.textMuted; font.pixelSize: 12
                    }
                    MouseArea {
                        anchors.fill: parent
                        enabled: parent.redialable
                        onClicked: page.dial(String(modelData.number).replace(/[ ()\-.]/g, ""), page.dialTarget)
                    }
                }
            }
            Column {
                anchors.centerIn: recentList; spacing: 10
                visible: recentList.count === 0
                CockpitIcon { width: 36; height: 36; kind: "call"; ink: Theme.textMuted; anchors.horizontalCenter: parent.horizontalCenter }
                Text { text: page.available ? "No recent calls this session" : "Call history unavailable"; color: Theme.textSecondary; font.pixelSize: 15
                    anchors.horizontalCenter: parent.horizontalCenter }
            }
        }

        // ---------------- Contacts (from the selected music phone) -------
        Item {
            visible: page.rightTab === "contacts"
            x: 0; y: 60; width: parent.width; height: parent.height - y
            Text {
                id: contactStatus
                x: 20; width: parent.width - 40; height: 24; elide: Text.ElideRight; textFormat: Text.PlainText
                text: page.contactPhone ? contactBook.status : "Connect the approved music phone for calls."
                color: Theme.textSecondary; font.pixelSize: 13
            }
            ListView {
                id: contactList
                x: 12; y: 28; width: parent.width - 24; height: parent.height - y - 12
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                model: contactBook.entries
                delegate: Item {
                    required property var modelData
                    width: contactList.width; height: 58
                    Rectangle { anchors.bottom: parent.bottom; x: 8; width: parent.width - 16; height: 1; color: Theme.panelBorder }
                    Text {
                        anchors.verticalCenter: parent.verticalCenter; x: 12; width: parent.width - 24
                        textFormat: Text.PlainText; elide: Text.ElideRight
                        text: modelData.name + "   " + modelData.number
                        color: page.contactPhone.length > 0 && page.canDial ? Theme.textPrimary : Theme.textMuted
                        font.pixelSize: 16
                    }
                    MouseArea {
                        anchors.fill: parent
                        enabled: page.contactPhone.length > 0 && page.canDial
                        onClicked: page.dial(modelData.number, page.contactPhone)
                    }
                }
            }
        }

        // ---------------- Keypad ------------------------------------------
        Item {
            visible: page.rightTab === "keypad"
            x: 0; y: 60; width: parent.width; height: parent.height - y
            Column {
                anchors.horizontalCenter: parent.horizontalCenter
                spacing: 8
                Text {
                    width: 3 * 120 + 16; height: 36; horizontalAlignment: Text.AlignHCenter; verticalAlignment: Text.AlignVCenter
                    elide: Text.ElideLeft
                    text: page.digits || "Enter number"
                    color: page.digits ? Theme.textPrimary : Theme.textMuted; font.pixelSize: 24
                }
                Grid {
                    columns: 3; spacing: 8
                    Repeater {
                        model: ["1","2","3","4","5","6","7","8","9","+","0","⌫"]
                        delegate: Rectangle {
                            required property string modelData
                            width: 120; height: 50; radius: Theme.radiusSmall
                            color: keyTouch.pressed ? Theme.buttonPressed : Theme.buttonFill
                            Text { anchors.centerIn: parent; text: modelData; color: Theme.textPrimary; font.pixelSize: 22 }
                            MouseArea {
                                id: keyTouch
                                anchors.fill: parent
                                onClicked: {
                                    if (modelData === "⌫") page.digits = page.digits.slice(0, -1)
                                    else if (modelData === "+" ? !page.digits : page.digits.replace("+","").length < 15)
                                        page.digits += modelData
                                }
                            }
                        }
                    }
                }
                Rectangle {
                    id: callButton
                    width: 3 * 120 + 16; height: 52; radius: 26
                    readonly property bool ready: page.canDial && /[0-9]/.test(page.digits)
                    color: ready ? (callTouch.pressed ? Qt.darker(Theme.answerFill, 1.2) : Theme.answerFill) : Theme.buttonDisabled
                    Row {
                        anchors.centerIn: parent; spacing: 10
                        CockpitIcon { width: 20; height: 20; kind: "call"; ink: callButton.ready ? "#FFFFFF" : Theme.textMuted; glow: 0; anchors.verticalCenter: parent.verticalCenter }
                        Text { text: "Call"; color: callButton.ready ? "#FFFFFF" : Theme.textMuted; font.pixelSize: 17; font.weight: Font.DemiBold; anchors.verticalCenter: parent.verticalCenter }
                    }
                    MouseArea { id: callTouch; anchors.fill: parent; enabled: callButton.ready; onClicked: page.dial(page.digits, page.dialTarget) }
                }
                Text {
                    width: 3 * 120 + 16; wrapMode: Text.WordWrap; horizontalAlignment: Text.AlignHCenter
                    text: page.dialTarget ? (page.tel.dial_status || "") : "Connect the approved music phone for calls."
                    color: Theme.textSecondary; font.pixelSize: 12
                }
            }
        }
    }
}
