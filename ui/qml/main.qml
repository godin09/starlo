import QtQuick
import QtQuick.Window
import "components"
import "infotainment"

// Infotainment shell (previews/layout-preview-v2.png, mode-preview-*.png):
// top status strip (status, light/dark toggle, settings gear), page content,
// bottom tab bar (Media, Home, Phone, Maps). Colours come from Theme.
Window {
    id: mainWindow
    property string starMood: "calm"
    Timer { id: settleStar; interval: 7000; onTriggered: mainWindow.starMood="calm" }
    function expressStar(question, reply) {
        var text=(String(question||"")+" "+String(reply||"")).toLowerCase()
        starMood=/\b(sad|sorry|stressed|stressful|scared|worried|anxious|rough day|tough day|exhausted|upset|lonely|hurt|unhappy|bad day|not happy)\b/.test(text) ? "care" :
                 /\b(congratulations|celebrate|amazing|happy|excited|proud|wonderful|great news|passed)\b/.test(text) ? "joy" : "calm"
        settleStar.restart()
    }
    readonly property bool mapFullBleed: currentPage === 1
    readonly property bool hideMapDock: mapFullBleed && navigationPage.drivingFocus && !assistantPanel.visible && !powerDialog.visible
    width: 1024; height: 600
    minimumWidth: 1024; maximumWidth: 1024
    minimumHeight: 600; maximumHeight: 600
    visible: true
    title: "Starlo"
    color: Theme.bg
    flags: Qt.Window | Qt.FramelessWindowHint

    // Page ids: 0 Home (default), 1 Map, 2 Media, 3 Battery, 4 System, 5 Phone
    property int currentPage: 0
    readonly property var pageNames: ["Home", "Maps", "Media", "Sensors", "Settings", "Phone", "Climate preview"]
    // Bottom bar, left to right. Battery opens from the Home fuel/battery
    // cards; Settings opens from the gear in the status strip.
    readonly property var tabs: [
        { caption: "Media", symbol: "music", page: 2 },
        { caption: "Home",  symbol: "home",  page: 0 },
        { caption: "Phone", symbol: "call",  page: 5 },
        { caption: "Maps",  symbol: "navigate", page: 1 }
    ]
    // ---- Swipe between pages like phone home screens ----
    // Order follows the tab bar: Media, Home, Phone, Maps. Battery and Settings
    // are not in the row. Drag the page; let go past ~90 px (or flick) to move on.
    // The Nova bot and tab bar sit outside `content`, so they never move.
    readonly property var swipeOrder: tabs.map(t => t.page)
    readonly property int swipeIndex: swipeOrder.indexOf(currentPage)
    readonly property bool canSwipe: swipeIndex >= 0 && !assistantPanel.visible && !powerDialog.visible
    property real swipeX: 0
    function swipeMove(dx) {
        const edge = (dx > 0 && swipeIndex <= 0) || (dx < 0 && swipeIndex >= swipeOrder.length - 1)
        swipeSettle.stop(); swipeIn.stop()
        swipeX = edge ? dx * 0.25 : dx      // rubber band at the ends
    }
    function swipeEnd(dx, speed) {
        const step = (dx < -90 || speed < -700) ? 1 : (dx > 90 || speed > 700) ? -1 : 0
        if (!swipeStep(step)) swipeSettle.restart()
    }
    // step +1 = next page to the right, -1 = left. Returns false at the ends.
    function swipeStep(step) {
        const next = swipeIndex + step
        if (!canSwipe || step === 0 || next < 0 || next >= swipeOrder.length) return false
        swipeSettle.stop()
        swipeIn.from = step > 0 ? content.width * 0.55 : -content.width * 0.55
        currentPage = swipeOrder[next]
        swipeIn.restart()
        return true
    }
    // Desktop: arrow keys (not while typing in map search).
    Shortcut { sequence: "Left";  enabled: mainWindow.canSwipe && !navigationPage.searchOpen; onActivated: mainWindow.swipeStep(-1) }
    Shortcut { sequence: "Right"; enabled: mainWindow.canSwipe && !navigationPage.searchOpen; onActivated: mainWindow.swipeStep(1) }
    NumberAnimation { id: swipeIn; target: mainWindow; property: "swipeX"; to: 0; duration: 280; easing.type: Easing.OutCubic }
    NumberAnimation { id: swipeSettle; target: mainWindow; property: "swipeX"; to: 0; duration: 220; easing.type: Easing.OutBack }

    property string localClock: Qt.formatTime(new Date(), "hh:mm")
    Timer { interval: 1000; repeat: true; running: true; onTriggered: mainWindow.localClock = Qt.formatTime(new Date(), "hh:mm") }
    Shortcut { sequence: "Ctrl+Q"; onActivated: Qt.quit() }
    // Desktop convenience: Ctrl+1..6 switch pages, Ctrl+D toggles dark mode.
    Shortcut { sequence: "Ctrl+D"; onActivated: Theme.dark = !Theme.dark }
    Repeater {
        model: 7
        delegate: Item {
            required property int index
            Shortcut { sequence: "Ctrl+" + (index + 1); onActivated: mainWindow.currentPage = index }
        }
    }

    // Background chosen in Settings (theme colour, silk, gradients, cover, own picture).
    Backdrop { anchors.fill: parent; controller: clusterController }

    // Saved UI choices: background and Nova face (uiSettings = QSettings, src/ui_settings.h).
    Component.onCompleted: {
        Theme.backdrop = String(uiSettings.value("backdrop", "plain"))
        Theme.backdropImage = String(uiSettings.value("backdropImage", ""))
        Theme.novaSkin = Number(uiSettings.value("novaSkin", 0))
    }
    Connections {
        target: Theme
        function onBackdropChanged() { uiSettings.setValue("backdrop", Theme.backdrop) }
        function onBackdropImageChanged() { uiSettings.setValue("backdropImage", Theme.backdropImage) }
        function onNovaSkinChanged() { uiSettings.setValue("novaSkin", Theme.novaSkin) }
    }

    // Subtle grain over the background.
    Image {
        anchors.fill: parent
        source: "../assets/grain.png"   // qrc in the app, file in tools/preview
        fillMode: Image.Tile
        opacity: Theme.grainOpacity
        smooth: false
    }

    // ---------------- Top status strip ----------------
    Item {
        id: header
        z: 20
        Rectangle { anchors.fill: parent; visible: mainWindow.mapFullBleed; color: "#dc101929" }
        anchors.left: parent.left; anchors.right: parent.right; anchors.top: parent.top
        height: Theme.statusBarHeight
        // Power button (top-left). Opens the confirm dialog below.
        Rectangle {
            id: powerButton
            x: 12; anchors.verticalCenter: parent.verticalCenter
            width: 40; height: 34; radius: 10
            color: powerTouch.pressed ? Theme.dangerFill : Theme.overlay
            border.width: 1; border.color: Theme.stateError
            CockpitIcon { anchors.centerIn: parent; width: 20; height: 20; kind: "power"; ink: Theme.stateError }
            MouseArea { id: powerTouch; anchors.fill: parent; anchors.margins: -6; onClicked: powerDialog.visible = true }
        }
        Row {
            anchors.left: parent.left; anchors.leftMargin: 66; anchors.verticalCenter: parent.verticalCenter
            spacing: 14
            Text { text: mainWindow.localClock; font.pixelSize: 15; color: Theme.textPrimary; anchors.verticalCenter: parent.verticalCenter }
            Text {
                text: mainWindow.pageNames[mainWindow.currentPage].toUpperCase()
                font.pixelSize: 11; font.letterSpacing: Theme.captionSpacing; color: Theme.label
                anchors.verticalCenter: parent.verticalCenter
            }
            Text {
                visible: !offlinePanel.listening && (clusterController.voice.status || "") !== ""
                text: clusterController.voice.status || ""
                font.pixelSize: 12; color: Theme.label
                width: 140; elide: Text.ElideRight
                anchors.verticalCenter: parent.verticalCenter
            }
        }
        Text {
            anchors.centerIn: parent
            text: "Starlo"
            font.pixelSize: 19; font.weight: Font.DemiBold; font.letterSpacing: 3
            color: Theme.icon
        }
        Item {
            id: chatToggle
            objectName: "chatToggle"
            readonly property bool canStop: active || (offlinePanel.listening && !aiMicButton.phoneBusy && !assistantPanel.proposal.kind)
            function stopNow() {
                if (active) finish()
                else if (offlinePanel.listening) offlinePanel.gate(false,true)
                if (!assistantPanel.proposal.kind) assistantPanel.closeCard()
            }
            property bool active: false
            readonly property bool safe: clusterController.backendConnected && !aiMicButton.phoneBusy &&
                !systemPower.pending && !powerDialog.visible && !clusterController.voice.busy &&
                !clusterController.navigationReady && !clusterController.routeReady &&
                !(clusterController.speed > 0) 
            readonly property bool available: safe && !offlinePanel.listening && !assistantPanel.proposal.kind &&
                !assistantPanel.awaitingResults && !volumeCheck.running
            function finish() {
                if (!active) return
                active = false
                nextTurn.stop()

                if (offlinePanel.listening) offlinePanel.stopChat()
            }
            function turn() {
                if (!active || !available) { finish(); return }
                assistantPanel.closeCard()
                offlinePanel.startChat()
            }
            function toggle() {
                if (active) { finish(); return }
                if (!available) return
                active = true

                turn()
            }
            onSafeChanged: if (!safe && active) finish()

            Timer { id: nextTurn; interval: 650; onTriggered: chatToggle.turn() }

            Connections {
                target: offlinePanel
                function onChatDone(ok) {
                    if (!chatToggle.active) return
                    if (!ok) chatToggle.finish()
                    else nextTurn.restart()
                }
            }
        }
        Row {
            anchors.right: parent.right; anchors.rightMargin: 12; anchors.verticalCenter: parent.verticalCenter
            spacing: 14
            Row {
                spacing: 6; anchors.verticalCenter: parent.verticalCenter
                Rectangle { width: 7; height: 7; radius: 4; anchors.verticalCenter: parent.verticalCenter
                    color: clusterController.backendConnected ? Theme.stateOk : Theme.stateError }
                Text { text: clusterController.backendConnected ? "Backend" : "Backend offline"; font.pixelSize: 12
                    color: Theme.textSecondary; anchors.verticalCenter: parent.verticalCenter }
            }
            Row {
                spacing: 5; anchors.verticalCenter: parent.verticalCenter
                CockpitIcon { kind: "bluetooth"; width: 16; height: 16; anchors.verticalCenter: parent.verticalCenter
                    ink: clusterController.bleConnected ? Theme.accentGold : Theme.textMuted }
                Text { text: clusterController.bleConnected ? "Phone" : "No phone"; font.pixelSize: 12
                    color: clusterController.bleConnected ? Theme.textPrimary : Theme.textSecondary; anchors.verticalCenter: parent.verticalCenter }
            }
            Text {
                anchors.verticalCenter: parent.verticalCenter
                text: clusterController.sensorValid && isFinite(clusterController.battery) ? Number(clusterController.battery).toFixed(1) + " V" : "— V"
                font.pixelSize: 15; color: Theme.textPrimary
            }
            // Light / dark mode switch (sun = light, moon = dark).
            Rectangle {
                id: modeToggle
                anchors.verticalCenter: parent.verticalCenter
                width: 68; height: 32; radius: 16
                color: Theme.overlay; border.width: 1; border.color: Theme.overlayBorder
                Rectangle {
                    width: 26; height: 26; radius: 13; y: 3
                    x: Theme.dark ? parent.width - width - 3 : 3
                    color: Theme.icon
                }
                CockpitIcon { x: 8; anchors.verticalCenter: parent.verticalCenter; width: 16; height: 16; kind: "sun"
                    ink: Theme.dark ? Theme.icon : Theme.textOnAccent; glow: Theme.dark ? Theme.glowBlur : 0 }
                CockpitIcon { x: parent.width - 24; anchors.verticalCenter: parent.verticalCenter; width: 16; height: 16; kind: "moon"
                    ink: Theme.dark ? Theme.textOnAccent : Theme.icon; glow: Theme.dark ? 0 : Theme.glowBlur }
                MouseArea { anchors.fill: parent; onClicked: Theme.dark = !Theme.dark }
            }
            // Settings (System page).
            Rectangle {
                anchors.verticalCenter: parent.verticalCenter
                width: 36; height: 32; radius: 10
                color: mainWindow.currentPage === 4 ? Theme.tabSelected : (gearTouch.pressed ? Theme.buttonPressed : Theme.overlay)
                border.width: 1; border.color: mainWindow.currentPage === 4 ? Theme.tabSelectedBorder : Theme.overlayBorder
                CockpitIcon { anchors.centerIn: parent; width: 19; height: 19; kind: "settings"
                    ink: mainWindow.currentPage === 4 ? Theme.accentGold : Theme.icon }
                MouseArea { id: gearTouch; anchors.fill: parent; onClicked: mainWindow.currentPage = 4 }
            }
        }
    }

    // ---------------- Page content ----------------
    Item {
        id: content
        Item { id: mapFullHost; parent: mainWindow.contentItem; anchors.fill: parent; z: 1 }
        anchors.top: header.bottom; anchors.topMargin: 4
        anchors.bottom: tabBar.top; anchors.bottomMargin: 10
        anchors.left: parent.left; anchors.leftMargin: 12
        anchors.right: parent.right; anchors.rightMargin: 12
        transform: Translate { x: mainWindow.swipeX }
        opacity: 1 - Math.min(0.35, Math.abs(mainWindow.swipeX) / (width * 1.6))

        property real wheelAcc: 0
        function wheelPages(d) {
            if (d === 0 || wheelRest.running) return
            wheelAcc += d
            if (Math.abs(wheelAcc) >= 120) {
                mainWindow.swipeStep(wheelAcc < 0 ? 1 : -1)
                wheelAcc = 0
                wheelRest.restart()
            }
        }
        Timer { id: wheelRest; interval: 450; onTriggered: content.wheelAcc = 0 }

        HomePage {
            id: homePage
            anchors.fill: parent
            controller: clusterController
            mapStatus: navigationPage.mapStatus
            visible: mainWindow.currentPage === 0
            onOpenBattery: mainWindow.currentPage = 3
            onOpenMedia: mainWindow.currentPage = 2
            onOpenClimate: mainWindow.currentPage = 6
        }
        // Single map instance: embedded on Home, full size on the Map tab.
        NavigationPage {
            id: navigationPage
            onExitGuidance: if (mainWindow.currentPage === 1) mainWindow.currentPage = 0
            parent: mainWindow.currentPage === 0 ? homePage.mapSlot : (mainWindow.mapFullBleed ? mapFullHost : content)
            anchors.fill: parent
            controller: clusterController
            compact: mainWindow.currentPage === 0
            visible: mainWindow.currentPage === 0 || mainWindow.currentPage === 1
        }
        MediaPage { anchors.fill: parent; controller: clusterController; visible: mainWindow.currentPage === 2 }
        TelemetryPage { id: sensors22; anchors.fill: parent; controller: clusterController; visible: mainWindow.currentPage === 3
            onOpenClimate: mainWindow.currentPage = 6 }
        ClimatePage { id: climate22; anchors.fill: parent; controller: clusterController; visible: mainWindow.currentPage === 6 }
        SettingsPage { id: studioSettings; anchors.fill: parent; controller: clusterController; mapStatus: navigationPage.mapStatus; visible: mainWindow.currentPage === 4 }
        CallPage { id: phonePage; anchors.fill: parent; controller: clusterController; visible: mainWindow.currentPage === 5 }
    }

    // Page swipe works ONLY from the left and right edge strips of the page
    // (edgeWidth px each). A drag that starts in the middle never changes page, so
    // sliders, the map, the album cover and the climate controls keep their own drags.
    // Taps and presses still pass through the strips to the controls underneath.
    // Laptop: mouse drag in a strip, or touchpad / Shift+wheel while the pointer is over one.
    readonly property int edgeWidth: 80
    Repeater {
        model: [0, 1]
        delegate: Item {
            required property int modelData
            z: 30
            width: mainWindow.edgeWidth
            x: modelData === 0 ? 0 : mainWindow.width - width
            anchors.top: content.top; anchors.bottom: content.bottom
            DragHandler {
                target: null
                yAxis.enabled: false
                enabled: mainWindow.canSwipe
                onTranslationChanged: if (active) mainWindow.swipeMove(translation.x)
                onActiveChanged: if (!active) mainWindow.swipeEnd(mainWindow.swipeX, centroid.velocity.x)
            }
            WheelHandler {
                orientation: Qt.Horizontal
                target: null
                enabled: mainWindow.canSwipe
                onWheel: (event) => content.wheelPages(event.angleDelta.x)
            }
            WheelHandler {
                orientation: Qt.Vertical
                acceptedModifiers: Qt.ShiftModifier
                target: null
                enabled: mainWindow.canSwipe
                onWheel: (event) => content.wheelPages(event.angleDelta.y !== 0 ? event.angleDelta.y : event.angleDelta.x)
            }
        }
    }

    // ---------------- Bottom tab bar ----------------
    Rectangle {
        id: tabBar
        z: 20
        opacity: mainWindow.hideMapDock ? 0 : 1
        enabled: !mainWindow.hideMapDock
        Behavior on opacity { NumberAnimation { duration: 180 } }
        anchors.left: parent.left; anchors.leftMargin: 12
        anchors.right: parent.right; anchors.rightMargin: 12
        anchors.bottom: parent.bottom; anchors.bottomMargin: 10
        height: Theme.tabBarHeight
        radius: Theme.radius
        color: Theme.tabBar
        border.width: 1; border.color: Theme.panelBorder
        // Tabs split two and two around the Nova bot in the middle.
        Row {
            id: tabRow
            anchors.fill: parent; anchors.margins: 5
            spacing: 4
            readonly property int botGap: 124
            readonly property real tabWidth: (width - botGap - spacing * mainWindow.tabs.length) / mainWindow.tabs.length
            Repeater {
                model: mainWindow.tabs.slice(0, 2)
                delegate: NavTab {
                    required property var modelData
                    width: tabRow.tabWidth
                    caption: modelData.caption; symbol: modelData.symbol
                    selected: mainWindow.currentPage === modelData.page
                    onActivated: mainWindow.currentPage = modelData.page
                }
            }
            Item { width: tabRow.botGap; height: 1 }
            Repeater {
                model: mainWindow.tabs.slice(2)
                delegate: NavTab {
                    required property var modelData
                    width: tabRow.tabWidth
                    caption: modelData.caption; symbol: modelData.symbol
                    selected: mainWindow.currentPage === modelData.page
                    onActivated: mainWindow.currentPage = modelData.page
                }
            }
        }
    }

    // ---------------- Nova bot (AI Mic) ----------------
    // Sits in the middle of the tab bar and rises above it. Tap to talk.
    // Runs $VISTEON_MIC_SCRIPT through offlinePanel (src/panel_bridge.h).
    // "Hey Nova" wake word is left off (its wake package is missing on the Pi).
    Item {
        id: aiMicButton
        // Two quiet light arcs on each side leave the map and dock usable.
        Repeater {
            model: 2
            delegate: Row {
                required property int index
                x: index === 0 ? -42 : 114
                anchors.verticalCenter: parent.verticalCenter
                spacing: 4
                visible: chatToggle.canStop && !aiMicButton.phoneBusy && !powerDialog.visible
                Repeater {
                    model: 5
                    delegate: Rectangle {
                        required property int index
                        anchors.verticalCenter: parent.verticalCenter
                        width: 4; height: 34; radius: 2
                        color: /Reply|Speak|Play/i.test(offlinePanel.status || "") ? "#FFD18A" : bot.tint
                        opacity: 1 - Math.abs(index-2)*0.19
                        SequentialAnimation on scale {
                            running: parent.visible
                            loops: Animation.Infinite
                            NumberAnimation { to: 0.24; duration: 240 + index*40; easing.type: Easing.InOutSine }
                            NumberAnimation { to: 1; duration: 310 + index*36; easing.type: Easing.InOutSine }
                        }
                    }
                }
            }
        }
        Rectangle {
            objectName: "wakeDot"
            z: 4; width: 15; height: 15; radius: 8
            x: 87; y: 14
            visible: offlinePanel.nova && !aiMicButton.talking
            color: offlinePanel.armed ? "#51F5CD" : "#e2ae4e"
            border.width: 2; border.color: "#121a24"
        }
        opacity: chatToggle.canStop ? 1 : tabBar.opacity
        enabled: chatToggle.canStop || tabBar.enabled
        property bool phoneBusy: !!(clusterController.telephony.has_active_call || clusterController.telephony.dial_pending || (clusterController.telephony.active_call && clusterController.telephony.active_call.path))
        property bool ready: clusterController.backendConnected && !offlinePanel.listening && !phoneBusy && !clusterController.voice.busy
        property bool allowWake: ready && !volumeCheck.running && !chatToggle.active && !assistantPanel.awaitingResults && !assistantPanel.proposal.kind && !assistantPanel.visible && !powerDialog.visible && !systemPower.pending
        readonly property bool talking: chatToggle.active || offlinePanel.listening || clusterController.voice.busy === true
        onAllowWakeChanged: if (!allowWake) offlinePanel.gate(false,phoneBusy)
        onPhoneBusyChanged: if (phoneBusy) offlinePanel.gate(false,true)
        Timer {
            interval: 300; running: true; repeat: true
            onTriggered: offlinePanel.gate(aiMicButton.allowWake,aiMicButton.phoneBusy)
        }
        z: chatToggle.canStop ? 8600 : 50
        width: 108; height: 108
        anchors.horizontalCenter: tabBar.horizontalCenter
        anchors.bottom: tabBar.bottom; anchors.bottomMargin: 2

        // Soft halo in the bot's colour, then a glass disc for it to sit on.
        Rectangle {
            anchors.centerIn: parent
            width: 108; height: 108; radius: 54
            color: "transparent"; border.width: chatToggle.canStop ? 5 : 2
            border.color: chatToggle.canStop ? "#51F5CD" : Qt.rgba(bot.tint.r, bot.tint.g, bot.tint.b, aiMicButton.talking ? 0.9 : 0.45)
        }
        Rectangle {
            anchors.centerIn: parent
            width: 98; height: 98; radius: 49
            color: Qt.rgba(Theme.panelSolid.r, Theme.panelSolid.g, Theme.panelSolid.b, 0.72)
            border.width: 1; border.color: Theme.tabSelectedBorder
        }
        NovaFace {
            id: bot
            mood: mainWindow.starMood
            anchors.centerIn: parent
            width: 92; height: 92
            skin: Theme.novaSkin
            lively: true
            active: aiMicButton.talking
            opacity: aiMicButton.ready || aiMicButton.talking ? 1 : 0.55
            scale: botTouch.pressed ? 0.92 : 1
            Behavior on scale { NumberAnimation { duration: 90 } }
        }
        MouseArea {
            id: botTouch
            anchors.fill: parent
            enabled: chatToggle.canStop || aiMicButton.ready
            pressAndHoldInterval: 600
            property bool stopping: false
            onPressed: {
                stopping = chatToggle.canStop
                if (stopping) chatToggle.stopNow()
            }
            onClicked: {
                if (stopping) return
                if (chatToggle.canStop) chatToggle.stopNow()
                else if (aiMicButton.ready && !assistantPanel.proposal.kind && !assistantPanel.awaitingResults)
                    assistantPanel.startMic(false)
            }
            onPressAndHold: {
                if (stopping) return
                if (chatToggle.canStop) chatToggle.stopNow()
                else if (chatToggle.available) chatToggle.toggle()
                else if (!assistantPanel.proposal.kind && !assistantPanel.awaitingResults)
                    assistantPanel.display("", "Chat unavailable. Park, finish guidance and close pending confirmations.", {})
            }
        }
    }

    // AI Mic answer / confirmation card (Nova face on top).
    Rectangle {
        id: assistantPanel
        property string playbackPhone: ""
        property string startTarget: ""
        property string startMode: ""
        property string startSpeaker: ""
        property bool byWake: false
        property string powerRequest: ""
        function startMic(wake) {
            byWake = !!wake
            powerRequest = ""
            if (offlinePanel.listening) return
            volumeCheck.stop()
            startTarget = clusterController.telephony.dial_target || ""
            startMode = clusterController.bluetoothStatus.output_mode || ""
            startSpeaker = clusterController.bluetoothStatus.speaker || ""
            closeCard()
            let m = clusterController.bluetoothStatus.media
            playbackPhone = (m && m.available && !m.busy && m.address) || ""
            offlinePanel.listen(startTarget)
        }
        Timer {
            id: volumeCheck
            property int requested: 0
            property int previous: 0
            property bool raised: false
            property int checks: 0
            interval: 150
            repeat: true
            onTriggered: {
                let c = clusterController, t = c.telephony, bt = c.bluetoothStatus, v = bt.volume
                if (!assistantPanel.visible || !c.backendConnected || t.has_active_call || t.dial_pending ||
                    bt.output_mode !== assistantPanel.startMode || (bt.speaker || "") !== assistantPanel.startSpeaker) {
                    stop()
                    return
                }
                if (v && v.available && !v.busy && Number.isInteger(v.percent) && Math.abs(v.percent-requested)<=1 && (raised ? v.percent>previous : v.percent<previous) && !offlinePanel.listening) {
                    stop()
                    assistantPanel.response = "Volume " + v.percent + "%" + (v.muted ? " (muted)" : "")
                    if (!v.muted && v.percent > 0) offlinePanel.announceVolume(v.percent, raised)
                } else if (++checks >= 40) {
                    stop()
                    assistantPanel.response = "Volume change could not be confirmed."
                }
            }
        }
        function handleIntent(a) {
            let c = clusterController, t = c.telephony, bt = c.bluetoothStatus
            if (!c.backendConnected || t.has_active_call || t.dial_pending)
                return display(a.heard, "Cluster unavailable or call in progress.", {})
            if (a.type === "voiceDestination") {
                let d=c.destination || {}
                if (aiMicButton.phoneBusy || !bt || !bt.selected || !c.bleConnected || !d.available)
                    return display("", "Phone search is offline. Open Visteon Connect on the selected phone and reconnect.", {})
                if (d.busy || awaitingResults) return display("", "A phone search is already running.", {})
                let i=a.index
                if (i===-1 && typeof a.query==="string" && a.query.trim()) {
                    mainWindow.currentPage=1
                    navigationPage.showVoiceSearch(a.query)
                    voiceResultId=""
                    priorSearch=d.id || ""
                    searchPhone=bt.selected
                    awaitingResults=true
                    searchTimeout.restart()
                    c.destinationRequest(a.query,"",-1)
                    return
                }
                if (!Number.isInteger(i) || i<0 || i>4 || !navigationPage.phoneResultsVisible ||
                    !d.id || !d.rows || !d.rows[i] || searchPhone!==bt.selected || voiceResultId!==d.id)
                    return display("", "Search for a place first, then choose a visible result.", {})
                return display("", "Start route to "+d.rows[i]+"?", {kind:"destination", label:"Start route",
                    selected:bt.selected, query:"", search:d.id, index:i, row:d.rows[i]})
            }

            if (a.type === "settingsSection" && Number.isInteger(a.section) && a.section>=0 && a.section<6) {
                if (aiMicButton.phoneBusy || systemPower.pending || powerDialog.visible) return
                mainWindow.currentPage=4
                studioSettings.openSection(a.section)
                return
            }
            if (a.type === "powerAsk") {
                if (byWake || !Number.isFinite(c.speed) || systemPower.pending || c.destination.busy || c.routeReady || c.navigationReady || c.speed > 0)
                    return display(a.heard,"Park, end guidance and use the AI Mic button for power controls.",{})
                powerRequest=a.operation
                let label=a.operation==="restart" ? "Restart" : "Shut down"
                return display(a.heard,label+" the Pi? Confirm only while parked.",{kind:"powerTap",operation:a.operation,label:label})
            }
            if (a.type === "step" && (a.delta === 5 || a.delta === -5)) {
                let v = bt.volume
                if (!v || !v.available || v.busy || !Number.isFinite(v.percent) || v.percent<0 || v.percent>100 ||
                    !startMode || bt.output_mode !== startMode || (bt.speaker || "") !== startSpeaker)
                    return display(a.heard, "Speaker changed or busy. Try again.", {})
                let n = Math.max(0, Math.min(100, v.percent + a.delta))
                if (n === v.percent) return display(a.heard, "Volume already at " + n + "%", {})
                if (aiMicButton.phoneBusy) return
                display(a.heard, "Volume requested " + n + "%", {})
                volumeCheck.previous = v.percent
                volumeCheck.requested = n
                volumeCheck.raised = a.delta > 0
                volumeCheck.checks = 0
                volumeCheck.restart()
                c.setSpeakerVolume(n)
                return
            }
            if (a.type !== "lookup" || !startTarget || t.dial_target !== startTarget)
                return display(a.heard, "Connect the calling phone and try again.", {})
            let result = offlinePanel.findPerson(startTarget, a.name)
            if (result.choices) return display(a.heard, "Choose a contact (" + result.choices.length + " matches). Scroll for more.",
                {kind:"pickNumber",target:startTarget,query:a.name,choices:result.choices})
            if (!result.number) return display(a.heard, result.error, {})
            display(a.heard, (result.suggestion ? "Possible match. Call " : "Call ") + result.name + " ending in " + result.number.slice(-4) + "?",
                    {kind:"brioCall", label:"Call", target:startTarget, query:a.name,
                     name:result.name, number:result.number})
        }
        function runPlayback(method) {
            let address = playbackPhone
            playbackPhone = ""
            let c = clusterController
            let m = c.bluetoothStatus.media
            if (["Play","Pause","Next","Previous"].indexOf(method) < 0) return
            if (!address || !c.backendConnected || aiMicButton.phoneBusy ||
                !m || !m.available || m.busy || m.address !== address) {
                display("", "Music phone changed, unavailable or busy. Try again.", {})
                return
            }
            c.controlMedia(method,address)
        }
        z: 8500
        anchors.horizontalCenter: parent.horizontalCenter
        anchors.bottom: parent.bottom
        anchors.bottomMargin: chatToggle.canStop ? 128 : 18
        width: Math.min(parent.width - 48, 740)
        height: panelContent.height + 36
        radius: 18
        color: Theme.dialog
        border.color: Theme.overlayBorder
        visible: false
        property var proposal: ({})
        property bool awaitingResults: false
        property string voiceResultId: ""
        property string priorSearch: ""
        property string searchPhone: ""
        property string heard: ""
        property string response: ""

        function closeCard() {
            awaitingResults = false
            searchTimeout.stop()
            visible = false
            proposal = {}
            expiry.stop()
        }
        function display(question, reply, action) {
            awaitingResults = false
            searchTimeout.stop()
            heard = question
            response = reply.split("\nFirst token")[0]
            proposal = action || {}
            guard.restart()
            textArea.contentY = 0
            visible = true
            scheduleExpiry()
        }
        function scheduleExpiry() {
            expiry.stop()
            if (!visible || awaitingResults) return
            if (!proposal.kind && offlinePanel.listening) return
            expiry.interval = proposal.kind === "pickNumber" ? 35000 : proposal.kind ? 20000 : 2500
            expiry.start()
        }
        function apply() {
            if (!visible || !expiry.running || guard.running) return
            let a = proposal
            closeCard()
            let c = clusterController
            let t = c.telephony
            let bt = c.bluetoothStatus
            let dest = c.destination
            if (!c.backendConnected || a.kind === "power" || a.kind === "dial") return
            if (a.kind === "powerTap") {
                if (byWake || !Number.isFinite(c.speed) || !powerRequest || a.operation !== powerRequest || aiMicButton.phoneBusy || offlinePanel.listening || systemPower.pending || dest.busy || c.routeReady || c.navigationReady || c.speed > 0) return
                powerRequest=""
                if(a.operation==="restart") systemPower.reboot()   // our gated reboot (VISTEON_ENABLE_POWEROFF)
                else if(a.operation==="shutdown") systemPower.shutdown()
                return
            }
            if (a.kind === "brioCall") {
                if (t.has_active_call || t.dial_pending || !a.target || a.target !== t.dial_target)
                    return display("", "Phone changed or busy.", {})
                let now = offlinePanel.findPerson(a.target, a.query)
                if (a.choices) {
                    if (!now.choices || now.choices.length !== a.choices.length)
                        return display("", "Contacts changed. Please try again.", {})
                    for (let i=0;i<now.choices.length;i++)
                        if (now.choices[i].number !== a.choices[i].number || now.choices[i].name !== a.choices[i].name)
                            return display("", "Contacts changed. Please try again.", {})
                    now = now.choices[a.index]
                }
                if (!now.number || now.number !== a.number || now.name !== a.name)
                    return display("", "Contacts changed. Please try again.", {})
                c.dialNumber(now.number, a.target)
                return
            }
            switch (a.kind) {
            case "call":
                if (!t.active_call || a.path !== t.active_call.path || a.state !== t.active_call.state) break
                c.requestCallAction(a.path, a.method)
                return
            case "media":
                if (!bt.media || !bt.media.available || bt.media.busy || a.address !== bt.media.address) break
                c.controlMedia(a.method,a.address)
                return
            case "volume":
            case "mute":
                if (!bt.volume || !bt.volume.available || bt.volume.busy || a.mode !== bt.output_mode) break
                if (a.kind === "volume") {
                    if(!Number.isInteger(a.percent) || a.percent<0 || a.percent>100 || !Number.isFinite(bt.volume.percent) ||
                        bt.output_mode!==startMode || (bt.speaker || "")!==startSpeaker || aiMicButton.phoneBusy) return
                    if(bt.volume.percent===a.percent) return
                    display("", "Volume requested "+a.percent+"%", {})
                    volumeCheck.previous=bt.volume.percent
                    volumeCheck.requested=a.percent
                    volumeCheck.raised=a.percent>bt.volume.percent
                    volumeCheck.checks=0
                    volumeCheck.restart()
                    c.setSpeakerVolume(a.percent)
                }
                else c.setSpeakerMute(a.muted)
                return
            case "guidance":
                if (!dest.available) break
                c.setVoiceMuted(a.muted)
                return
            case "output":
                c.selectAudioOutput(a.mode)
                mainWindow.currentPage = 4
                studioSettings.openSection(3)
                return
            case "page":
                mainWindow.currentPage = a.page
                if (a.contacts) phonePage.rightTab = "contacts"
                return
            case "theme":
                Theme.dark = a.dark
                return
            case "destination":
                if (aiMicButton.phoneBusy || t.has_active_call || t.dial_pending || !c.bleConnected || !dest.available || dest.busy || a.selected !== bt.selected) break
                if (a.index >= 0 && (dest.id !== a.search || !dest.rows || dest.rows.length <= a.index || dest.rows[a.index] !== a.row)) break
                mainWindow.currentPage = 1
                if (navigationPage.searchOpen !== undefined) navigationPage.searchOpen = a.index < 0
                if (a.index < 0) {
                    priorSearch = dest.id || ""
                    searchPhone = a.selected
                    awaitingResults = true
                    searchTimeout.restart()
                }
                c.destinationRequest(a.query,a.search,a.index)
                return
            }
            display("", "Device or call state changed. Please ask again.", {})
        }
        Timer {
            id: searchTimeout
            interval: 61000
            onTriggered: assistantPanel.display("", "No search response. Check the navigation phone.", {})
        }
        Timer { id: guard; interval: 650 }
        Timer { id: expiry; onTriggered: assistantPanel.closeCard() }
        Connections {
            target: offlinePanel
            function onListeningChanged() {
                if (assistantPanel.visible && !assistantPanel.proposal.kind)
                    assistantPanel.scheduleExpiry()
            }
        }
        Connections {
            target: offlinePanel
            function onLocalIntent(a) { if (!chatToggle.active) assistantPanel.handleIntent(a) }
            function onActivated() { if (aiMicButton.allowWake) assistantPanel.startMic(true) }
            function onDirectPlayback(method) {
                if (chatToggle.active) return
                if(aiMicButton.phoneBusy)return
                assistantPanel.runPlayback(method)
            }
            function onReceived(card) { if (chatToggle.active && !card.chat27) return; mainWindow.expressStar(card.question,card.text); if (card.spoken32 && !(card.action && Object.keys(card.action).length)) return
                assistantPanel.display(card.question,card.text,card.action) }
            function onFailure(text) { assistantPanel.display("",text,{}) }
        }
        Connections {
            target: clusterController
            function onTelephonyChanged() {
                let t = clusterController.telephony, a = assistantPanel.proposal
                if ((a.kind === "brioCall" || a.kind === "pickNumber") && (t.dial_target !== a.target || t.has_active_call || t.dial_pending))
                    assistantPanel.closeCard()
            }
            function onDestinationChanged() {
                if (!assistantPanel.awaitingResults) return
                let d = clusterController.destination
                if (!d.available || clusterController.bluetoothStatus.selected !== assistantPanel.searchPhone) {
                    assistantPanel.closeCard()
                    return
                }
                if (d.busy || !d.id || d.id === assistantPanel.priorSearch) return
                assistantPanel.voiceResultId=d.id
                let rows = d.rows || []
                let lines = []
                for (let i = 0; i < Math.min(rows.length,5); ++i)
                    lines.push((i+1) + ". " + rows[i])
                assistantPanel.display("Phone results • distances unverified", lines.length ?
                    lines.join("\n") + "\nSay “choose result one” or select on the map." :
                    (d.status || "No results returned."), {})
            }
            function onBackendConnectionChanged() { if (!clusterController.backendConnected) assistantPanel.closeCard() }
        }
        MouseArea { anchors.fill: parent }
        Rectangle {
            anchors.horizontalCenter: parent.horizontalCenter
            anchors.bottom: parent.top; anchors.bottomMargin: -11
            width: 68; height: 68; radius: 34; color: Theme.dialog
            visible: assistantPanel.y >= 58
            NovaFace { mood: mainWindow.starMood; anchors.fill: parent; anchors.margins: 3; skin: Theme.novaSkin }
        }
        Column {
            id: panelContent
            x: 20; y: 18
            width: parent.width - 40
            spacing: 12
            Text {
                width: parent.width
                visible: text.length > 0
                text: assistantPanel.heard
                textFormat: Text.PlainText
                elide: Text.ElideRight
                color: Theme.label
                font.pixelSize: 17
            }
            Flickable {
                id: textArea
                width: parent.width
                height: Math.min(238,answerText.implicitHeight)
                clip: true
                contentHeight: answerText.implicitHeight
                Text {
                    id: answerText
                    text: assistantPanel.response
                    textFormat: Text.PlainText
                    wrapMode: Text.Wrap
                    width: textArea.width
                    color: Theme.textPrimary
                    font.pixelSize: 21
                }
            }
            ListView {
                width: panelContent.width
                visible: count > 0
                height: Math.min(168,count*56)
                clip: true
                spacing: 4
                boundsBehavior: Flickable.StopAtBounds
                onModelChanged: positionViewAtBeginning()
                model: assistantPanel.proposal.choices && assistantPanel.proposal.kind === "pickNumber" ? assistantPanel.proposal.choices : []
                delegate: Rectangle {
                    width: panelContent.width; height: 48; radius: 10; color: Theme.buttonFill
                    Text {
                        anchors.left: parent.left; anchors.leftMargin: 12
                        anchors.right: phoneNumber.left; anchors.rightMargin: 8
                        anchors.verticalCenter: parent.verticalCenter
                        text: (modelData.suggestion ? "Possible: " : "") + modelData.name
                        textFormat: Text.PlainText; elide: Text.ElideRight
                        font.pixelSize: 18; color: Theme.textPrimary
                    }
                    Text {
                        id: phoneNumber
                        anchors.right: parent.right; anchors.rightMargin: 12
                        anchors.verticalCenter: parent.verticalCenter
                        text: modelData.number; textFormat: Text.PlainText
                        font.pixelSize: 17; color: Theme.label
                    }
                    MouseArea {
                        anchors.fill: parent
                        enabled: !guard.running
                        onClicked: {
                            let a=assistantPanel.proposal
                            if (!expiry.running || guard.running || a.kind !== "pickNumber" || !a.choices[index]) return
                            let item=a.choices[index]
                            assistantPanel.display(assistantPanel.heard,"Call "+item.name+" on "+item.number+"?",
                                {kind:"brioCall",label:"Call",target:a.target,query:a.query,choices:a.choices,
                                 index:index,name:item.name,number:item.number})
                        }
                    }
                }
            }
            Row {
                visible: !chatToggle.canStop
                spacing: 16
                Rectangle {
                    width: 184; height: 52; radius: 10; color: Theme.buttonFill
                    Text {
                        anchors.centerIn: parent
                        text: assistantPanel.proposal.kind ? "Cancel" : "Close"
                        font.pixelSize: 18; color: Theme.textPrimary
                    }
                    MouseArea { anchors.fill: parent; onClicked: { chatToggle.finish(); assistantPanel.closeCard() } }
                }
                Rectangle {
                    visible: !!assistantPanel.proposal.kind && assistantPanel.proposal.kind !== "pickNumber"
                    width: 184; height: 52; radius: 10
                    color: assistantPanel.proposal.kind === "powerTap" ? Theme.dangerFill : Theme.answerFill
                    Text {
                        anchors.centerIn: parent
                        text: assistantPanel.proposal.label || "Apply"
                        font.pixelSize: 18; color: Theme.textPrimary
                    }
                    MouseArea { anchors.fill: parent; enabled: !guard.running; onClicked: assistantPanel.apply() }
                }
            }
        }
    }

    // Incoming / ongoing call banner over every page except Phone.
    CallBanner {
        z: 9000
        anchors.horizontalCenter: parent.horizontalCenter
        y: 6
        controller: clusterController
        suppressed: mainWindow.currentPage === 5
        onOpenPhone: mainWindow.currentPage = 5
    }

    // Power-off confirmation. Set `confirmPowerOff: false` to shut down on first tap instead.
    Rectangle {
        id: powerDialog
        property bool confirmPowerOff: true
        anchors.fill: parent; z: 9500; visible: false; color: Theme.scrim
        onVisibleChanged: if (visible && !confirmPowerOff) systemPower.shutdown()
        MouseArea { anchors.fill: parent }   // swallow touches behind the dialog
        Rectangle {
            anchors.centerIn: parent; width: 420; height: 220; radius: Theme.radius
            color: Theme.dialog; border.width: 1; border.color: Theme.overlayBorder
            Column {
                anchors.centerIn: parent; spacing: 18; width: parent.width - 48
                Text {
                    width: parent.width; horizontalAlignment: Text.AlignHCenter
                    text: systemPower.pending ? systemPower.status : "Power off the system?"
                    font.pixelSize: 22; font.weight: Font.DemiBold; color: Theme.textPrimary
                }
                Text {
                    width: parent.width; horizontalAlignment: Text.AlignHCenter; wrapMode: Text.WordWrap
                    visible: !systemPower.pending
                    text: systemPower.status !== "" ? systemPower.status : "The Raspberry Pi will shut down safely."
                    font.pixelSize: 14; color: Theme.textSecondary
                }
                Row {
                    spacing: 16; anchors.horizontalCenter: parent.horizontalCenter
                    visible: !systemPower.pending
                    Rectangle {
                        width: 160; height: 52; radius: 10; color: cancelTouch.pressed ? Theme.buttonPressed : Theme.buttonFill
                        Text { anchors.centerIn: parent; text: "Cancel"; color: Theme.textPrimary; font.pixelSize: 17 }
                        MouseArea { id: cancelTouch; anchors.fill: parent; onClicked: powerDialog.visible = false }
                    }
                    Rectangle {
                        width: 160; height: 52; radius: 10; color: offTouch.pressed ? Theme.rejectFill : Theme.dangerFill
                        Text { anchors.centerIn: parent; text: "Power off"; color: Theme.textPrimary; font.pixelSize: 17; font.weight: Font.DemiBold }
                        MouseArea { id: offTouch; anchors.fill: parent; onClicked: systemPower.shutdown() }
                    }
                }
            }
        }
    }


    Loader {
        id: v22Startup
        anchors.fill: parent
        z: 9999
        active: !skipIntro
        sourceComponent: IntroSplash { onFinished: v22Startup.active = false }
        Timer { running: v22Startup.active; interval: 17000; onTriggered: v22Startup.active = false }
    }
}
