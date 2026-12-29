import QtQuick

// Vehicle sensors page. Opened from the Fuel, Battery and Temp tiles on Home.
// Battery, fuel and temperature side by side. When the backend has not supplied
// a value the number stays blank (no "--" placeholders) and the caption explains.
Rectangle {
    id: page
    required property var controller
    signal openClimate()
    color: Theme.panel; radius: Theme.radius; border.width: 1; border.color: Theme.panelBorder

    readonly property real batteryPct: Number(controller.batteryPercent)
    readonly property bool batteryOk: isFinite(batteryPct) && batteryPct >= 0 && batteryPct <= 100
    readonly property bool batteryLow: batteryOk && controller.batteryFault
    readonly property real fuelPct: Math.max(0, Math.min(100, Number(controller.fuel)))
    readonly property bool fuelOk: (controller.sensorValid || controller.boardReporting) && isFinite(Number(controller.fuel))
    readonly property bool fuelLow: fuelOk && controller.lowFuel
    readonly property real temperature: Number(controller.temperature)
    readonly property bool temperatureOk: isFinite(temperature)

    component LevelCard: Rectangle {
        id: card
        property string iconKind
        property string title
        property bool ok
        property real percent
        property bool low
        property color accent
        property string okCaption
        property string lowCaption
        property string missingCaption
        property string unit: "%"
        property real scale: 100       // value that fills the bar
        width: (page.width - 88) / 3; height: 250; color: Theme.card; radius: 14
        Column {
            anchors.fill: parent; anchors.margins: 22; spacing: 14
            CockpitIcon { kind: card.iconKind; ink: card.low ? Theme.stateWarning : card.accent; width: 32; height: 32 }
            Text { text: card.title; font.pixelSize: 16; color: Theme.textSecondary }
            Item {
                width: parent.width; height: 50
                Text {
                    id: valueText
                    anchors.bottom: parent.bottom
                    text: card.ok ? Math.round(card.percent) : ""
                    font.pixelSize: 42; font.weight: Font.DemiBold; color: Theme.textPrimary
                }
                Text {
                    visible: card.ok; text: card.unit
                    anchors.left: valueText.right; anchors.leftMargin: 6
                    anchors.baseline: valueText.baseline
                    font.pixelSize: 22; color: Theme.textSecondary
                }
            }
            Rectangle {
                width: parent.width; height: 6; radius: 3; color: Theme.track
                Rectangle {
                    height: parent.height; radius: 3
                    width: card.ok ? parent.width * Math.max(0, Math.min(1, card.percent / card.scale)) : 0
                    color: card.low ? Theme.stateWarning : card.accent
                }
            }
            Text {
                width: parent.width; wrapMode: Text.WordWrap
                text: !card.ok ? card.missingCaption : card.low ? card.lowCaption : card.okCaption
                font.pixelSize: 13; color: card.low ? Theme.stateWarning : Theme.textSecondary
            }
        }
    }

    Column {
        anchors.fill: parent; anchors.margins: 28; spacing: 18
        Text { text: "Vehicle sensors"; font.pixelSize: 28; font.weight: Font.DemiBold; color: Theme.textPrimary }
        Row {
            spacing: 16
            LevelCard {
                iconKind: "battery"; title: "Battery level"; accent: Theme.accentEmerald
                ok: page.batteryOk; percent: page.batteryOk ? page.batteryPct : 0; low: page.batteryLow
                okCaption: "Battery level"; lowCaption: "Low battery"
                missingCaption: "Battery level unavailable"
            }
            LevelCard {
                iconKind: "fuel"; title: "Fuel level"; accent: Theme.accentGold
                ok: page.fuelOk; percent: page.fuelOk ? page.fuelPct : 0; low: page.fuelLow
                okCaption: "Fuel level"; lowCaption: "Low fuel"
                missingCaption: "Sensor unavailable"
            }
            LevelCard {
                iconKind: "temperature"; title: "Temperature"; accent: Theme.accentSky
                unit: "°C"; scale: 80
                Text {
                    anchors.top: parent.top; anchors.right: parent.right; anchors.margins: 22
                    text: "Climate  ›"; font.pixelSize: 14; color: Theme.accentSky
                }
                MouseArea { anchors.fill: parent; onClicked: page.openClimate() }
                ok: page.temperatureOk; percent: page.temperatureOk ? page.temperature : 0
                low: page.controller.temperatureHigh
                okCaption: "Normal"; lowCaption: "Too hot (60 °C or more)"
                missingCaption: "Temperature sensor not reporting"
            }
        }
        Text {
            text: page.controller.boardReporting ? "ESP32 readings" : page.controller.sensorValid ? "Sensors reporting" : "Sensors unavailable"
            color: (page.controller.sensorValid || page.controller.boardReporting) ? Theme.accentEmerald : Theme.textSecondary; font.pixelSize: 14
        }
    }
}
