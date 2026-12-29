import QtQuick
import "../components"

Item {
    id: root
    width: Theme.screenWidth
    height: Theme.mainContentHeight

    Column {
        anchors.fill: parent
        anchors.margins: 16
        spacing: 14

        // -------------------------------------------------------------
        // Row 1: Quick Launch Infotainment Automotive Cards
        // -------------------------------------------------------------
        Row {
            width: parent.width
            spacing: 12

            Repeater {
                model: [
                    { title: "MAPS & NAV", icon: "◈", sub: "Avinashi Rd Active", accent: Theme.accentCyan },
                    { title: "PHONE & BLE", icon: "⌘", sub: "VISTEON_CLUSTER_BLE", accent: Theme.accentEmerald },
                    { title: "MEDIA HUB", icon: "♫", sub: "Kavinsky - OutRun", accent: Theme.accentAmber },
                    { title: "VEHICLE HEALTH", icon: "⚙", sub: "All Subsystems Nominal", accent: Theme.accentCyan }
                ]

                delegate: Rectangle {
                    width: (root.width - 32 - 36) / 4
                    height: 82
                    radius: 10
                    color: Theme.cardSurface
                    border.color: Theme.cardBorder
                    border.width: 1

                    Row {
                        anchors.centerIn: parent
                        spacing: 12

                        Text {
                            text: modelData.icon
                            color: modelData.accent
                            font.family: Theme.fontDisplay
                            font.pixelSize: 22
                            anchors.verticalCenter: parent.verticalCenter
                        }

                        Column {
                            spacing: 3
                            anchors.verticalCenter: parent.verticalCenter

                            Text {
                                text: modelData.title
                                color: Theme.textPrimary
                                font.family: Theme.fontDisplay
                                font.pixelSize: 11
                                font.bold: true
                                font.letterSpacing: 1.0
                            }

                            Text {
                                text: modelData.sub
                                color: Theme.textSecondary
                                font.family: Theme.fontDisplay
                                font.pixelSize: 10
                                elide: Text.ElideRight
                                width: 130
                            }
                        }
                    }
                }
            }
        }

        // -------------------------------------------------------------
        // Row 2: Live Diagnostics (Anti-Slosh Comparison + CAN IDS + BLE Monitor)
        // -------------------------------------------------------------
        Row {
            width: parent.width
            spacing: 14

            // Card 1: Anti-Slosh DSP Comparison (Raw Fuel vs EMA Filtered)
            Rectangle {
                width: 310
                height: 330
                radius: 12
                color: Theme.cardSurface
                border.color: Theme.cardBorder
                border.width: 1

                Column {
                    anchors.fill: parent
                    anchors.margins: 16
                    spacing: 14

                    Text {
                        text: "ANTI-SLOSH DSP FILTERING"
                        color: Theme.accentCyan
                        font.family: Theme.fontDisplay
                        font.pixelSize: 11
                        font.bold: true
                        font.letterSpacing: 1.2
                    }

                    Text {
                        text: "Compares unfiltered raw tank oscillations against firmware EMA low-pass damping (α = 0.05)."
                        color: Theme.textSecondary
                        font.family: Theme.fontDisplay
                        font.pixelSize: 11
                        wrapMode: Text.WordWrap
                        width: parent.width
                    }

                    // Raw Fuel Bar (Showing Slosh Waves)
                    Column {
                        width: parent.width
                        spacing: 6

                        Item {
                            width: parent.width
                            height: 18

                            Text {
                                anchors.left: parent.left
                                anchors.verticalCenter: parent.verticalCenter
                                text: "RAW FUEL (SLOSH TRANSIENTS)"
                                color: Theme.textSecondary
                                font.family: Theme.fontDisplay
                                font.pixelSize: 10
                                font.bold: true
                            }

                            Text {
                                anchors.right: parent.right
                                anchors.verticalCenter: parent.verticalCenter
                                text: clusterController ? clusterController.rawFuel.toFixed(1) + "%" : "68.4%"
                                color: Theme.alertAmber
                                font.family: Theme.fontNumeric
                                font.pixelSize: 12
                                font.bold: true
                            }
                        }

                        Rectangle {
                            width: parent.width
                            height: 12
                            radius: 6
                            color: "#0B0E14"
                            border.color: Theme.cardBorder

                            Rectangle {
                                width: Math.max(12, parent.width * ((clusterController ? clusterController.rawFuel : 68.0) / 100.0))
                                height: parent.height
                                radius: 6
                                color: Theme.alertAmber
                            }
                        }
                    }

                    // Filtered Fuel Bar (Smooth EMA)
                    Column {
                        width: parent.width
                        spacing: 6

                        Item {
                            width: parent.width
                            height: 18

                            Text {
                                anchors.left: parent.left
                                anchors.verticalCenter: parent.verticalCenter
                                text: "FILTERED FUEL (EMA DAMPED)"
                                color: Theme.textSecondary
                                font.family: Theme.fontDisplay
                                font.pixelSize: 10
                                font.bold: true
                            }

                            Text {
                                anchors.right: parent.right
                                anchors.verticalCenter: parent.verticalCenter
                                text: clusterController ? clusterController.fuel.toFixed(1) + "%" : "65.2%"
                                color: Theme.accentEmerald
                                font.family: Theme.fontNumeric
                                font.pixelSize: 12
                                font.bold: true
                            }
                        }

                        Rectangle {
                            width: parent.width
                            height: 12
                            radius: 6
                            color: "#0B0E14"
                            border.color: Theme.cardBorder

                            Rectangle {
                                width: Math.max(12, parent.width * ((clusterController ? clusterController.fuel : 65.0) / 100.0))
                                height: parent.height
                                radius: 6
                                color: Theme.accentEmerald
                            }
                        }
                    }

                    // DSP Metrics Box
                    Rectangle {
                        width: parent.width
                        height: 58
                        radius: 6
                        color: "#080B10"
                        border.color: Theme.cardBorder

                        Column {
                            anchors.centerIn: parent
                            spacing: 3
                            Text {
                                text: "EMA Alpha: 0.05  |  Sample Rate: 20 Hz"
                                color: Theme.textSecondary
                                font.family: Theme.fontNumeric
                                font.pixelSize: 11
                            }
                            Text {
                                text: "Slosh Noise Rejection: 92.4% Attenuation"
                                color: Theme.accentEmerald
                                font.family: Theme.fontDisplay
                                font.pixelSize: 11
                                font.bold: true
                            }
                        }
                    }
                }
            }

            // Card 2: SocketCAN Intrusion Detection System (IDS)
            Rectangle {
                width: 354
                height: 330
                radius: 12
                color: Theme.cardSurface
                border.color: (clusterController && clusterController.idsStatus === "INTRUSION_DETECTED") ? Theme.alertRed : Theme.cardBorder
                border.width: (clusterController && clusterController.idsStatus === "INTRUSION_DETECTED") ? 2 : 1

                Column {
                    anchors.fill: parent
                    anchors.margins: 16
                    spacing: 12

                    Item {
                        width: parent.width
                        height: 24

                        Text {
                            anchors.left: parent.left
                            anchors.verticalCenter: parent.verticalCenter
                            text: "SOCKETCAN IDS MONITOR"
                            color: (clusterController && clusterController.idsStatus === "INTRUSION_DETECTED") ? Theme.alertRed : Theme.accentAmber
                            font.family: Theme.fontDisplay
                            font.pixelSize: 11
                            font.bold: true
                            font.letterSpacing: 1.2
                        }

                        Rectangle {
                            anchors.right: parent.right
                            anchors.verticalCenter: parent.verticalCenter
                            width: 100
                            height: 22
                            radius: 11
                            color: (clusterController && clusterController.idsStatus === "INTRUSION_DETECTED") ? "#3D0D0D" : "#072B1A"
                            border.color: (clusterController && clusterController.idsStatus === "INTRUSION_DETECTED") ? Theme.alertRed : Theme.accentEmerald

                            Text {
                                anchors.centerIn: parent
                                text: clusterController ? clusterController.idsStatus : "SECURE"
                                color: (clusterController && clusterController.idsStatus === "INTRUSION_DETECTED") ? Theme.alertRed : Theme.accentEmerald
                                font.family: Theme.fontDisplay
                                font.pixelSize: 10
                                font.bold: true
                            }
                        }
                    }

                    // Threat Statistics Grid
                    Grid {
                        columns: 2
                        columnSpacing: 16
                        rowSpacing: 10
                        width: parent.width

                        Column {
                            spacing: 2
                            Text { text: "TOTAL CAN FRAMES"; color: Theme.textSecondary; font.family: Theme.fontDisplay; font.pixelSize: 9; font.bold: true }
                            Text { text: clusterController ? clusterController.idsTotalPackets.toString() : "1,450"; color: Theme.textPrimary; font.family: Theme.fontNumeric; font.pixelSize: 16; font.bold: true }
                        }

                        Column {
                            spacing: 2
                            Text { text: "FLAGGED SPOOFS / ATTACKS"; color: Theme.textSecondary; font.family: Theme.fontDisplay; font.pixelSize: 9; font.bold: true }
                            Text { text: clusterController ? clusterController.idsFlaggedCount.toString() : "0"; color: (clusterController && clusterController.idsFlaggedCount > 0) ? Theme.alertRed : Theme.accentEmerald; font.family: Theme.fontNumeric; font.pixelSize: 16; font.bold: true }
                        }

                        Column {
                            spacing: 2
                            Text { text: "BUS CHANNEL"; color: Theme.textSecondary; font.family: Theme.fontDisplay; font.pixelSize: 9; font.bold: true }
                            Text { text: "vcan0 (Virtual SocketCAN)"; color: Theme.textPrimary; font.family: Theme.fontDisplay; font.pixelSize: 11; font.bold: true }
                        }

                        Column {
                            spacing: 2
                            Text { text: "THREAT LEVEL"; color: Theme.textSecondary; font.family: Theme.fontDisplay; font.pixelSize: 9; font.bold: true }
                            Text { text: clusterController ? clusterController.idsThreatLevel : "LOW"; color: (clusterController && clusterController.idsThreatLevel === "CRITICAL") ? Theme.alertRed : Theme.accentEmerald; font.family: Theme.fontDisplay; font.pixelSize: 11; font.bold: true }
                        }
                    }

                    // Interactive Attack Test & Reset Buttons
                    Row {
                        spacing: 10
                        anchors.horizontalCenter: parent.horizontalCenter

                        Rectangle {
                            width: 140
                            height: 36
                            radius: 6
                            color: "#2C1212"
                            border.color: Theme.alertRed
                            border.width: 1

                            Text {
                                anchors.centerIn: parent
                                text: "TEST CAN SPOOF"
                                color: Theme.alertRed
                                font.family: Theme.fontDisplay
                                font.pixelSize: 10
                                font.bold: true
                            }

                            MouseArea {
                                anchors.fill: parent
                                onClicked: {
                                    if (clusterController) clusterController.triggerTestAttack("SPOOF");
                                }
                            }
                        }

                        Rectangle {
                            width: 140
                            height: 36
                            radius: 6
                            color: "#0F1A15"
                            border.color: Theme.accentEmerald
                            border.width: 1

                            Text {
                                anchors.centerIn: parent
                                text: "RESET IDS STATE"
                                color: Theme.accentEmerald
                                font.family: Theme.fontDisplay
                                font.pixelSize: 10
                                font.bold: true
                            }

                            MouseArea {
                                anchors.fill: parent
                                onClicked: {
                                    if (clusterController) clusterController.resetIds();
                                }
                            }
                        }
                    }
                }
            }

            // Card 3: BlueZ BLE GATT Packet Monitor
            Rectangle {
                width: parent.width - 310 - 354 - 28
                height: 330
                radius: 12
                color: Theme.cardSurface
                border.color: Theme.cardBorder
                border.width: 1

                Column {
                    anchors.fill: parent
                    anchors.margins: 16
                    spacing: 12

                    Text {
                        text: "BLE GATT MONITOR"
                        color: Theme.accentCyan
                        font.family: Theme.fontDisplay
                        font.pixelSize: 11
                        font.bold: true
                        font.letterSpacing: 1.2
                    }

                    Column {
                        spacing: 6
                        Text { text: "DEVICE ADVERTISED:"; color: Theme.textSecondary; font.pixelSize: 10; font.bold: true }
                        Text { text: "VISTEON_CLUSTER_BLE"; color: Theme.accentCyan; font.family: Theme.fontNumeric; font.pixelSize: 12; font.bold: true }
                    }

                    Column {
                        spacing: 6
                        Text { text: "SERVICE UUID:"; color: Theme.textSecondary; font.pixelSize: 10; font.bold: true }
                        Text { text: "12345678-...-abcdef0"; color: Theme.textPrimary; font.family: Theme.fontNumeric; font.pixelSize: 11 }
                    }

                    Column {
                        spacing: 6
                        Text { text: "CURRENT ROUTE MANEUVER:"; color: Theme.textSecondary; font.pixelSize: 10; font.bold: true }
                        Text {
                            text: (clusterController ? clusterController.navManeuver.toUpperCase() : "STRAIGHT") + " on " + (clusterController ? clusterController.navStreet : "Avinashi Rd")
                            color: Theme.textPrimary
                            font.family: Theme.fontDisplay
                            font.pixelSize: 12
                            font.bold: true
                        }
                    }

                    Rectangle {
                        width: parent.width
                        height: 58
                        radius: 6
                        color: "#080B10"
                        border.color: Theme.cardBorder

                        Column {
                            anchors.centerIn: parent
                            spacing: 3
                            Text {
                                text: "Char 1 (Nav In): ...abcdef1 (JSON Write)"
                                color: Theme.textSecondary
                                font.family: Theme.fontNumeric
                                font.pixelSize: 10
                            }
                            Text {
                                text: "Char 2 (Telem Out): ...abcdef2 (1Hz Notify)"
                                color: Theme.accentCyan
                                font.family: Theme.fontNumeric
                                font.pixelSize: 10
                            }
                        }
                    }
                }
            }
        }
    }
}
