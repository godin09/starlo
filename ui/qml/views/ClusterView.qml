import QtQuick
import "../components"

Item {
    id: root
    width: Theme.screenWidth
    height: Theme.mainContentHeight

    // 3-Zone Architecture (320px Left | 384px Center | 320px Right = 1024px Total)
    Row {
        anchors.fill: parent

        // =============================================================
        // Left Zone (320px): Turn-by-Turn Navigation & Fuel/Range
        // =============================================================
        Item {
            width: Theme.leftZoneWidth
            height: parent.height

            Column {
                anchors.centerIn: parent
                width: parent.width - 30
                spacing: 16

                NavigationCard {
                    width: parent.width
                    navigationActive: clusterController ? clusterController.navigationReady : false
                    statusText: clusterController ? clusterController.navStatus : "PHONE DISCONNECTED"
                    maneuver: clusterController ? clusterController.navManeuver : ""
                    distance: clusterController ? clusterController.navDistance : ""
                    street: clusterController ? clusterController.navStreet : ""
                    eta: clusterController ? clusterController.navEta : ""
                    remaining: clusterController ? clusterController.navRemaining : ""
                }

                FuelRangeGauge {
                    width: parent.width
                    fuelPercent: clusterController ? clusterController.fuel : 65.0
                    sensorValid: clusterController ? clusterController.sensorValid : false
                    rangeKm: clusterController ? clusterController.rangeKm : 87
                }
            }
        }

        // =============================================================
        // Center Zone (384px): Precision Radial Speedometer & PRND
        // =============================================================
        Item {
            width: Theme.centerZoneWidth
            height: parent.height

            RadialSpeedometer {
                anchors.centerIn: parent
                currentSpeed: clusterController ? clusterController.speed : 0.0
                activeGear: clusterController ? clusterController.gear : "D"
            }
        }

        // =============================================================
        // Right Zone (320px): Battery, Trip/Odo, and Media Player
        // =============================================================
        Item {
            width: Theme.rightZoneWidth
            height: parent.height

            Column {
                anchors.centerIn: parent
                width: parent.width - 30
                spacing: 14

                BatteryGauge {
                    width: parent.width
                    batteryVoltage: clusterController ? clusterController.battery : 12.60
                    sensorValid: clusterController ? clusterController.sensorValid : false
                }

                // Trip A & Odometer Card
                Rectangle {
                    width: parent.width
                    height: 82
                    radius: 12
                    color: Theme.cardSurface
                    border.color: Theme.cardBorder
                    border.width: 1

                    Row {
                        anchors.centerIn: parent
                        spacing: 24

                        Column {
                            spacing: 4
                            Text {
                                text: "TRIP A"
                                color: Theme.textSecondary
                                font.family: Theme.fontDisplay
                                font.pixelSize: 10
                                font.bold: true
                                font.letterSpacing: 1.0
                            }
                            Text {
                                text: clusterController ? clusterController.tripA.toFixed(1) + " km" : "48.2 km"
                                color: Theme.textPrimary
                                font.family: Theme.fontNumeric
                                font.pixelSize: 15
                                font.bold: true
                            }
                        }

                        Rectangle {
                            width: 1
                            height: 36
                            color: Theme.cardBorder
                            anchors.verticalCenter: parent.verticalCenter
                        }

                        Column {
                            spacing: 4
                            Text {
                                text: "ODOMETER"
                                color: Theme.textSecondary
                                font.family: Theme.fontDisplay
                                font.pixelSize: 10
                                font.bold: true
                                font.letterSpacing: 1.0
                            }
                            Text {
                                text: clusterController ? clusterController.odometer.toString() + " km" : "12450 km"
                                color: Theme.textPrimary
                                font.family: Theme.fontNumeric
                                font.pixelSize: 15
                                font.bold: true
                            }
                        }
                    }
                }

                // Compact Media Widget
                Rectangle {
                    width: parent.width
                    height: 108
                    radius: 12
                    color: Theme.cardSurface
                    border.color: Theme.cardBorder
                    border.width: 1

                    Column {
                        anchors.fill: parent
                        anchors.margins: 14
                        spacing: 8

                        Item {
                            width: parent.width
                            height: 18

                            Text {
                                anchors.left: parent.left
                                anchors.verticalCenter: parent.verticalCenter
                                text: "NOW PLAYING"
                                color: Theme.textSecondary
                                font.family: Theme.fontDisplay
                                font.pixelSize: 10
                                font.bold: true
                                font.letterSpacing: 1.2
                            }

                            Text {
                                anchors.right: parent.right
                                anchors.verticalCenter: parent.verticalCenter
                                text: clusterController && clusterController.mediaPlaying ? "▶ PLAYING" : "❚❚ PAUSED"
                                color: Theme.accentCyan
                                font.family: Theme.fontDisplay
                                font.pixelSize: 9
                                font.bold: true
                            }
                        }

                        Text {
                            text: clusterController ? clusterController.mediaTitle : "Nightcall"
                            color: Theme.textPrimary
                            font.family: Theme.fontDisplay
                            font.pixelSize: 14
                            font.bold: true
                            elide: Text.ElideRight
                            width: parent.width
                        }

                        Text {
                            text: clusterController ? clusterController.mediaArtist : "Kavinsky"
                            color: Theme.textSecondary
                            font.family: Theme.fontDisplay
                            font.pixelSize: 12
                            elide: Text.ElideRight
                            width: parent.width
                        }
                    }

                    MouseArea {
                        anchors.fill: parent
                        onClicked: {
                            if (clusterController) {
                                clusterController.toggleMedia();
                            }
                        }
                    }
                }
            }
        }
    }
}
