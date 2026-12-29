import QtQuick
import QtLocation
import QtPositioning

Item {
    id: surface
    property var controller: null
    property bool testMode: false
    property bool followGps: true
    property bool overlaysAdded: false
    property point markerPixel: Qt.point(NaN, NaN)
    property real controlsTop: 170
    property real safeTop: 0
    property real safeBottom: 0
    property bool missingTile: false
    clip: true
    property int testStep: 0

    property var pinned: null
    property point pinPosition: Qt.point(-100, -100)
    property var previousView: null

    function pinPlace(place) {
        if (!place || !mapView.map.mapReady) return false
        zoomMotion.stop()
        tiltMotion.stop()
        if (!pinned) {
            previousView = {
                center: mapView.map.center,
                zoom: mapView.map.zoomLevel,
                follow: followGps,
                bearing: mapView.map.bearing
            }
        }
        mapView.map.bearing = 0
        followGps = false
        pinned = place
        mapView.map.zoomLevel = Math.min(16.6, mapView.map.maximumZoomLevel)
        mapView.map.center = QtPositioning.coordinate(place.lat, place.lon)
        syncTiltToZoom()
        projectPin()
        return true
    }

    function projectPin() {
        if (!pinned || !mapView.map.mapReady) return
        var p = mapView.map.fromCoordinate(QtPositioning.coordinate(pinned.lat, pinned.lon), true)
        pinPosition = isFinite(p.x) && isFinite(p.y) ? mapView.map.mapToItem(surface, p.x, p.y) : Qt.point(-100, -100)
    }

    function clearPin() {
        pinned = null
        if (!previousView) return
        mapView.map.zoomLevel = previousView.zoom
        mapView.map.center = previousView.center
        mapView.map.bearing = previousView.bearing
        followGps = previousView.follow
        previousView = null
        syncTiltToZoom()
        centerOnGps()
        refreshMarker()
    }

    Timer {
        interval: 60
        running: surface.visible && surface.pinned !== null
        repeat: true
        onTriggered: surface.projectPin()
    }

    Item {
        visible: surface.pinned !== null
        z: 2
        x: surface.pinPosition.x
        y: surface.pinPosition.y
        Rectangle { x: -9; y: -22; width: 18; height: 18; color: "#e03e52"; rotation: 45 }
        Rectangle {
            x: -15; y: -37; width: 30; height: 30; radius: 15
            color: "#e03e52"; border.color: "white"; border.width: 2
            Rectangle { anchors.centerIn: parent; width: 10; height: 10; radius: 5; color: "white" }
        }
    }

    Rectangle {
        visible: surface.pinned !== null
        z: 5
        radius: 14
        anchors.horizontalCenter: parent.horizontalCenter
        anchors.bottom: parent.bottom
        anchors.bottomMargin: surface.safeBottom + 42
        width: Math.min(surface.width - 140, 380)
        height: 46
        color: Theme.dark ? "#e6101929" : "#e8142438"
        border.width: 1
        border.color: "#528dbbe0"
        Text {
            x: 14; width: parent.width - 78; anchors.verticalCenter: parent.verticalCenter
            text: surface.pinned ? surface.pinned.name : ""
            textFormat: Text.PlainText
            elide: Text.ElideRight
            color: Theme.textPrimary
            font.pixelSize: 15
        }
        Text {
            anchors.right: parent.right; anchors.rightMargin: 14; anchors.verticalCenter: parent.verticalCenter
            text: "Clear"; color: Theme.accentGold; font.pixelSize: 14; font.weight: Font.DemiBold
        }
        MouseArea { anchors.fill: parent; onClicked: surface.clearPin() }
    }

    // Unified continuous 2D <-> 3D zoom-driven perspective camera.
    property bool cameraSet: false
    property real flatZoom: 14.4
    property real cityZoom: 17.0
    // Camera inputs come from the navigation phone. Never synthesize a GPS fix.
    readonly property real pace: {
        if (!controller || !gpsValid || testMode) return 0
        var v = controller.mapKmh
        if (!(v >= 0) && controller.sensorValid) v = controller.speed
        return isFinite(v) && v >= 0 ? Math.min(145, v) : 0
    }
    readonly property real nextMeters: controller && controller.navigationReady &&
        typeof controller.driveInfo.distance_m==="number" ? controller.driveInfo.distance_m : -1
    readonly property bool approach: routeView && nextMeters >= 0 && nextMeters <= 140 &&
        controller.navManeuver !== "" && controller.navManeuver !== "straight"
    readonly property real guidanceZoom: {
        var cruise = 17.65 - Math.max(0,Math.min(1,(pace-12)/88))*1.62
        return approach ? Math.max(cruise, 17.52-Math.min(0.7,pace/140)) : cruise
    }
    readonly property real driveZoom: 17.3 - Math.max(0,Math.min(1,(pace-12)/88))*1.38
    property bool flatLock: false
    property bool dragging: false
    readonly property bool autoPose: visible && fullGuidance && gpsValid && !testMode && !pinned && !dragging
    function adjustZoom() {
        if (!autoPose || !routeView || !followGps || flatLock || manualZoom.running || !cameraSet) return
        if (Math.abs(mapView.map.zoomLevel-guidanceZoom)>0.14) easeZoom(guidanceZoom)
    }
    onGuidanceZoomChanged: Qt.callLater(surface.adjustZoom)
    onDriveZoomChanged: if (driveCamera && !liveRouteVisible && !flatLock && !manualZoom.running && !dragging && visible) Qt.callLater(surface.applyDrivePose)
    Timer {
        id: manualZoom
        interval: 12000
        onTriggered: surface.adjustZoom()
    }
    function zoomBy(step) {
        manualZoom.restart()
        easeZoom(mapView.map.zoomLevel+step)
    }
    function resumeFollow() {
        if (!gpsValid || pinned || !mapView.map.mapReady) return
        followGps = true
        manualZoom.stop()
        applyDrivePose()
        centerOnGps()
        refreshMarker()
    }
    Timer {
        id: returnDelay
        interval: 8000
        running: surface.autoPose && !surface.followGps
        onTriggered: if (surface.autoPose && !surface.followGps) surface.resumeFollow()
    }
    property double fixTime: 0
    property real glideMs: 360
    readonly property var shownFix: glide.running && cameraFix ? cameraFix : gpsCoordinate
    readonly property real anchorY: approach ? 0.635 : (0.68+Math.min(1,pace/90)*0.073)
    property real cameraY: anchorY
    Behavior on cameraY { NumberAnimation { duration: 460; easing.type: Easing.InOutQuad } }
    onCameraYChanged: if (cameraSet && driveCamera) centerOnGps()

    // Keep the endpoint tied to the actual route geometry, including after rerouting.
    property point finishPixel: Qt.point(-200,-200)
    readonly property real routeLength: {
        var path = liveRoutePath
        var d = 0
        for(var i=1;i<path.length;i++) d += path[i-1].distanceTo(path[i])
        return d
    }
    function projectFinish() {
        if (!liveRouteVisible || !fullGuidance || pinned) {
            finishPixel=Qt.point(-200,-200)
            return
        }
        var pt=mapView.map.fromCoordinate(liveRoutePath[liveRoutePath.length-1],true)
        finishPixel=isFinite(pt.x) && isFinite(pt.y) ? mapView.map.mapToItem(surface,pt.x,pt.y) : Qt.point(-200,-200)
    }
    onLiveRouteVisibleChanged: Qt.callLater(surface.projectFinish)
    onLiveRoutePathChanged: Qt.callLater(surface.projectFinish)
    Item {
        id: finishFlag
        z: 2.9
        x: surface.finishPixel.x
        y: surface.finishPixel.y
        visible: surface.liveRouteVisible && surface.fullGuidance && !surface.pinned &&
            x>16 && x<surface.width-36 && y>surface.safeTop+52 && y<surface.height-surface.safeBottom &&
            (!isFinite(surface.markerPixel.x) || Math.hypot(x-surface.markerPixel.x,y-surface.markerPixel.y)>57)
        Rectangle { x:-7;y:-7;width:14;height:14;radius:7;color:"#ffcb70";border.width:3;border.color:"#10243c" }
        Rectangle { x:-2;y:-43;width:4;height:41;radius:2;color:"#11233b" }
        Rectangle {
            y:-43;width:30;height:21;color:"#10243c";radius:3
            Grid {
                anchors.centerIn: parent; columns: 4
                Repeater {
                    model: 12
                    Rectangle { required property int index; width:6;height:5;color: (index+Math.floor(index/4))%2 ? "#ffcf78" : "#13273d" }
                }
            }
        }
    }

    property bool fullGuidance: false
    property bool hideTools: false

    readonly property real mapTilt: mapView.map.mapReady ? mapView.map.tilt : 0
    readonly property bool is3D: mapTilt >= 12
    readonly property bool perspective: is3D
    readonly property bool darkMap: Theme.dark
    readonly property bool gpsMoving: pace >= 4
    readonly property bool routeView: fullGuidance && liveRouteVisible && !testMode
    readonly property bool driveCamera: followGps && !pinned && gpsValid &&
        ((headingValid && (liveRouteVisible || testRouteVisible || gpsMoving)) ||
         (liveRouteVisible && isFinite(routeStartBearing)))
    readonly property bool immersive: routeView && driveCamera && is3D && !missingTile

    function desiredTiltForZoom(z) {
        var topTilt = routeView ? 60 : (driveCamera ? 54 : 50)
        var maxAllowed = Math.min(mapView.map.maximumTilt, topTilt)
        if (z <= 14.7) return 0
        if (z < 16.3) return ((z - 14.7) / 1.6) * Math.min(46, maxAllowed)
        if (z < 17.3) {
            var base46 = Math.min(46, maxAllowed)
            return base46 + ((z - 16.3) / 1.0) * (maxAllowed - base46)
        }
        return maxAllowed
    }

    function syncTiltToZoom() {
        if (!mapView.map.mapReady || !cameraSet || tiltMotion.running) return
        var target = desiredTiltForZoom(mapView.map.zoomLevel)
        if (Math.abs(mapView.map.tilt - target) > 0.25)
            mapView.map.tilt = target
        if (target < 1 && Math.abs(mapView.map.bearing) > 0.5 && !bearingMotion.running)
            bearingMotion.start()
    }

    NumberAnimation {
        id: tiltMotion
        target: mapView.map
        property: "tilt"
        duration: 420
        easing.type: Easing.OutCubic
    }

    function easeTilt(value) {
        if (!mapView.map.mapReady) return
        var clamped = Math.max(0, Math.min(mapView.map.maximumTilt, value))
        if (Math.abs(mapView.map.tilt - clamped) < 0.5) {
            mapView.map.tilt = clamped
            return
        }
        tiltMotion.stop()
        tiltMotion.from = mapView.map.tilt
        tiltMotion.to = clamped
        tiltMotion.start()
    }

    function applyDrivePose() {
        if (!cameraSet || pinned || dragging || manualZoom.running || !followGps || !mapView.map.mapReady) return
        var targetZ = flatLock ? flatZoom : (routeView ? guidanceZoom : (driveCamera ? driveZoom : cityZoom))
        if (Math.abs(mapView.map.zoomLevel - targetZ) > 0.22) {
            tiltMotion.stop()
            easeZoom(targetZ)
        } else {
            easeTilt(desiredTiltForZoom(mapView.map.zoomLevel))
        }
        aimCamera()
    }

    onRouteViewChanged: Qt.callLater(surface.applyDrivePose)
    onGpsMovingChanged: {
        if (gpsMoving && followGps && !pinned && !testMode && mapView.map.mapReady)
            Qt.callLater(surface.applyDrivePose)
    }

    // Atmospheric horizon fade that scales smoothly with 3D pitch (0 in 2D).
    Rectangle {
        visible: surface.mapTilt > 2 && !surface.missingTile && !surface.pinned
        opacity: Math.min(1, surface.mapTilt / 34)
        anchors.top: parent.top
        width: parent.width
        height: parent.height * (surface.immersive ? 0.30 : 0.22)
        z: 1
        gradient: Gradient {
            GradientStop { position: 0.0;  color: surface.darkMap ? "#cc131d2d" : "#d6c8e2f8" }
            GradientStop { position: 0.30; color: surface.darkMap ? "#78192538" : "#84dcedfc" }
            GradientStop { position: 0.65; color: surface.darkMap ? "#261d283a" : "#2ceaf4ff" }
            GradientStop { position: 1.0;  color: surface.darkMap ? "#001d283a" : "#00eef2f5" }
        }
    }

    function syncTheme() {
        var m = mapView.map
        if (!m.mapReady || m.supportedMapTypes.length < 2) return
        var wanted = m.supportedMapTypes[darkMap ? 1 : 0]
        if (m.activeMapType.name !== wanted.name) m.activeMapType = wanted
    }
    onDarkMapChanged: Qt.callLater(surface.syncTheme)

    function deltaAngle(target, current) {
        return ((target - current + 540) % 360) - 180
    }

    readonly property real routeStartBearing: {
        if (!liveRouteVisible || liveRoutePath.length < 2 || !gpsValid) return NaN
        var best = 0
        var bestDist = 1e9
        var lim = Math.min(liveRoutePath.length - 1, 25)
        for (var i = 0; i < lim; ++i) {
            var d = gpsCoordinate.distanceTo(liveRoutePath[i])
            if (d < bestDist) { bestDist = d; best = i }
        }
        if (bestDist > 60) return NaN
        for (var j = best + 1; j < liveRoutePath.length; ++j) {
            if (liveRoutePath[best].distanceTo(liveRoutePath[j]) >= 8)
                return liveRoutePath[best].azimuthTo(liveRoutePath[j])
        }
        return NaN
    }

    readonly property real effectiveHeading: (!testMode && (!headingValid || (!gpsMoving && gpsHeading === 0)) && isFinite(routeStartBearing))
        ? routeStartBearing : gpsHeading

    function aimCamera() {
        if (!cameraSet || !mapView.map.mapReady || !followGps || pinned) return
        var m = mapView.map
        var roadForward = driveCamera && m.tilt >= 15 && isFinite(effectiveHeading)
        var targetBearing = roadForward ? effectiveHeading : 0
        var delta = deltaAngle(targetBearing, m.bearing)
        if (Math.abs(delta) > 3 && !bearingMotion.running) bearingMotion.start()
        if (!zoomMotion.running) easeTilt(desiredTiltForZoom(m.zoomLevel))
        centerOnGps()
        refreshMarker()
    }

    onEffectiveHeadingChanged: if (driveCamera) Qt.callLater(surface.aimCamera)
    onGpsHeadingChanged: if (driveCamera) Qt.callLater(surface.aimCamera)
    onDriveCameraChanged: Qt.callLater(surface.applyDrivePose)
    onFollowGpsChanged: if (followGps) Qt.callLater(surface.aimCamera)
    onHeightChanged: if (cameraSet && driveCamera) Qt.callLater(surface.centerOnGps)

    Timer {
        id: bearingMotion
        interval: 45
        repeat: true
        onTriggered: {
            if (!surface.followGps || surface.pinned || !mapView.map.mapReady || !surface.visible) { stop(); return }
            var m = mapView.map
            var roadForward = surface.driveCamera && m.tilt >= 15 && isFinite(surface.effectiveHeading)
            var target = roadForward ? surface.effectiveHeading : 0
            var d = surface.deltaAngle(target, m.bearing)
            if (Math.abs(d) < 1.5) { m.bearing = target; stop() }
            else m.bearing = (m.bearing + Math.max(-12, Math.min(12, d * 0.28)) + 360) % 360
            surface.centerOnGps()
            surface.refreshMarker()
        }
    }

    // Compass pill (top-right, MBUX glass).
    Rectangle {
        z: 4
        anchors.right: parent.right
        anchors.rightMargin: 16
        anchors.top: parent.top
        anchors.topMargin: surface.safeTop + (surface.fullGuidance && surface.gpsValid ? 14 : 52)
        opacity: surface.hideTools ? 0 : 1
        Behavior on opacity { NumberAnimation { duration: 180 } }
        enabled: !surface.hideTools
        visible: opacity > 0 && surface.width >= 440 && surface.height >= 405 && mapView.map.mapReady
        width: 46; height: 46; radius: 23
        color: Theme.dark ? "#de0f1826" : "#e2142438"
        border.width: 1
        border.color: "#4a85b2d6"
        Item {
            anchors.fill: parent
            rotation: -mapView.map.bearing
            Text {
                anchors.top: parent.top; anchors.topMargin: 3; anchors.horizontalCenter: parent.horizontalCenter
                text: "N"; font.pixelSize: 10; font.bold: true; color: Theme.textPrimary
            }
            Canvas {
                width: 16; height: 22; anchors.centerIn: parent; anchors.verticalCenterOffset: 4
                onPaint: {
                    var c = getContext("2d")
                    c.beginPath(); c.moveTo(8, 0); c.lineTo(15, 14); c.lineTo(8, 11); c.lineTo(1, 14); c.closePath()
                    c.fillStyle = "#ff5b57"; c.fill()
                    c.beginPath(); c.moveTo(8, 22); c.lineTo(1, 15); c.lineTo(8, 12); c.lineTo(15, 15); c.closePath()
                    c.fillStyle = "#98b2cc"; c.fill()
                }
            }
        }
        MouseArea {
            anchors.fill: parent
            onClicked: {
                surface.followGps = false
                mapView.map.bearing = 0
                surface.refreshMarker()
            }
        }
    }

    function initCamera() {
        var m = mapView.map
        if (!m.mapReady) return
        zoomMotion.stop()
        tiltMotion.stop()
        var startZ = routeView ? guidanceZoom : (driveCamera ? driveZoom : cityZoom)
        m.zoomLevel = Math.min(m.maximumZoomLevel, startZ)
        cameraSet = true
        m.tilt = desiredTiltForZoom(m.zoomLevel)
        Qt.callLater(surface.aimCamera)
        centerOnGps()
        refreshMarker()
        reportCamera.restart()
    }

    Timer {
        id: reportCamera
        property int attempts: 0
        interval: 1200
        onTriggered: {
            if (!mapView.map.mapReady || mapView.map.error !== Map.NoError) return
            if (mapView.map.supportedMapTypes.length < 2 || mapView.map.tilt < 15) {
                if (++attempts < 5) restart()
                return
            }
            cockpitCamera.report(Math.round(mapView.map.tilt))
        }
    }

    // Local, synthetic geometry for stationary display testing only.
    readonly property var testPath: [
        QtPositioning.coordinate(11.0168, 76.9558),
        QtPositioning.coordinate(11.0175, 76.9565),
        QtPositioning.coordinate(11.0182, 76.9565),
        QtPositioning.coordinate(11.0182, 76.9574)
    ]
    readonly property var testHeadings: [44, 0, 90, 90]
    readonly property bool liveGpsValid: controller !== null && controller.positionValid &&
        isFinite(controller.latitude) && isFinite(controller.longitude) &&
        Math.abs(controller.latitude) <= 90 && Math.abs(controller.longitude) <= 180
    readonly property bool gpsValid: testMode ? testStep < testPath.length : liveGpsValid
    readonly property var gpsCoordinate: gpsValid ? (testMode ? testPath[testStep] :
        QtPositioning.coordinate(controller.latitude, controller.longitude)) : QtPositioning.coordinate()
    readonly property real gpsHeading: gpsValid ? (testMode ? testHeadings[testStep] : controller.heading) : NaN
    readonly property bool headingValid: isFinite(gpsHeading) && gpsHeading >= 0 && gpsHeading < 360
    readonly property string statusText: mapView.map.error !== Map.NoError ? "Map error" :
        mapView.map.mapReady ? "Initialized" : "Initializing"
    readonly property bool testRouteVisible: testMode && gpsValid && mapView.map.mapReady && overlaysAdded
    readonly property var liveRoutePath: {
        if (!controller)
            return []
        var points = controller.routePoints
        var path = []
        for (var i = 0; i < points.length; ++i)
            path.push(QtPositioning.coordinate(points[i].latitude, points[i].longitude))
        return path
    }
    property bool suppressRoute: false
    readonly property bool liveRouteVisible: !suppressRoute && !testMode && controller !== null &&
        controller.backendConnected && controller.routeReady &&
        controller.routeId === controller.geometryRouteId && liveRoutePath.length >= 2 &&
        mapView.map.mapReady && overlaysAdded

    function closeToGps() {
        if (!gpsValid || !mapView.map.mapReady)
            return false
        return mapView.map.center.distanceTo(gpsCoordinate) < 0.5
    }

    function centerOnGps() {
        if (!gpsValid || !followGps || !mapView.map.mapReady) return
        if (driveCamera && mapView.map.tilt >= 20 && height > 300 && width > 420) {
            mapView.map.alignCoordinateToPoint(glide.running && cameraFix ? cameraFix : gpsCoordinate, Qt.point(width * 0.5, height * cameraY))
            return
        }
        if (!glide.running && closeToGps()) return
        mapView.map.center = shownFix
    }

    function installOverlays() {
        if (!mapView.map.mapReady || overlaysAdded)
            return
        mapView.map.addMapItem(testLine)
        mapView.map.addMapItem(routeEdge)
        mapView.map.addMapItem(liveLine)
        mapView.map.addMapItem(routeLight)
        overlaysAdded = true
    }

    function refreshMarker() {
        projectFinish()
        if (!gpsValid || !mapView.map.mapReady) {
            markerPixel = Qt.point(NaN, NaN)
            return
        }
        var p = mapView.map.fromCoordinate(shownFix, true)
        markerPixel = isFinite(p.x) && isFinite(p.y) ?
            mapView.map.mapToItem(surface, p.x, p.y) : Qt.point(NaN, NaN)
    }

    property var cameraFix: null
    property var fromFix: null
    property double moveStart: 0

    function acceptFix() {
        glide.stop()
        if (!gpsValid) {
            cameraFix = null
            refreshMarker()
            return
        }
        var stamp = Date.now()
        var dt = stamp-fixTime
        fixTime = stamp
        glideMs = Math.min(850,Math.max(140,dt*0.86))
        var span = cameraFix ? cameraFix.distanceTo(gpsCoordinate) : 0
        if (visible && followGps && !pinned && dt>0 && dt<2300 && span > 0.5 && span < Math.max(32,pace*0.45)) {
            fromFix = cameraFix
            moveStart = Date.now()
            glide.start()
        } else {
            cameraFix = gpsCoordinate
            centerOnGps()
        }
        refreshMarker()
    }

    Timer {
        id: glide
        interval: 40
        repeat: true
        onTriggered: {
            if (!surface.gpsValid || !surface.followGps || surface.pinned || !surface.visible) {
                stop()
                surface.cameraFix = null
                return
            }
            var t = (Date.now() - surface.moveStart) / surface.glideMs
            if (t >= 1 || t < 0) {
                stop()
                surface.cameraFix = surface.gpsCoordinate
            } else {
                var a = surface.fromFix
                var b = surface.gpsCoordinate
                var k = t * (1.28 - 0.28*t)
                surface.cameraFix = QtPositioning.coordinate(
                    a.latitude + (b.latitude - a.latitude) * k,
                    (a.longitude + surface.deltaAngle(b.longitude, a.longitude) * k + 540) % 360 - 180)
            }
            surface.centerOnGps()
            surface.refreshMarker()
        }
    }

    onGpsCoordinateChanged: Qt.callLater(surface.acceptFix)
    onVisibleChanged: if (visible) Qt.callLater(surface.aimCamera)
    onWidthChanged: if (cameraSet && driveCamera) Qt.callLater(surface.centerOnGps)

    NumberAnimation {
        id: zoomMotion
        target: mapView.map
        property: "zoomLevel"
        duration: 620
        easing.type: Easing.OutCubic
    }

    function easeZoom(value) {
        var m = mapView.map
        tiltMotion.stop()
        zoomMotion.stop()
        zoomMotion.from = m.zoomLevel
        zoomMotion.to = Math.min(m.maximumZoomLevel, Math.max(m.minimumZoomLevel, value))
        zoomMotion.start()
    }

    Connections {
        target: mapView.map
        function onZoomLevelChanged() {
            surface.syncTiltToZoom()
            if (zoomMotion.running && surface.followGps) surface.centerOnGps()
            surface.refreshMarker()
        }
        function onTiltChanged() {
            surface.refreshMarker()
        }
    }

    onGpsValidChanged: {
        if (!gpsValid) { glide.stop(); cameraFix=null; fixTime=0 }
        centerOnGps()
        refreshMarker()
    }

    Timer {
        interval: 50
        repeat: true
        running: surface.visible && surface.gpsValid && mapView.map.mapReady
        onTriggered: surface.refreshMarker()
    }

    Component.onCompleted: {
        if (mapView.map.mapReady && !cameraSet) initCamera()
        installOverlays()
        centerOnGps()
    }

    Timer {
        interval: 1800
        repeat: true
        running: surface.testMode
        onTriggered: surface.testStep = (surface.testStep + 1) % (surface.testPath.length + 2)
    }

    Plugin {
        id: mapPlugin
        name: "maplibre"
        PluginParameter {
            name: "maplibre.map.styles"
            value: luxeStyles
        }
    }

    MapView {
        id: mapView
        map.onSupportedMapTypesChanged: Qt.callLater(surface.syncTheme)
        anchors.fill: parent
        map.plugin: mapPlugin
        map.center: QtPositioning.coordinate(11.0168, 76.9558)
        map.zoomLevel: 15
        map.onMapReadyChanged: {
            console.log("Visteon map ready:", map.mapReady)
            surface.syncTheme()
            surface.installOverlays()
            if (map.mapReady) Qt.callLater(surface.initCamera)
            surface.centerOnGps()
            surface.refreshMarker()
        }
        PointHandler {
            onActiveChanged: {
                surface.dragging=active
                if (active) { zoomMotion.stop(); tiltMotion.stop() }
                else if (surface.followGps) manualZoom.restart()
            }
            onPointChanged: {
                if (active) {
                    var dx = point.position.x - point.pressPosition.x
                    var dy = point.position.y - point.pressPosition.y
                    if (dx * dx + dy * dy > 64)
                        surface.followGps = false
                }
            }
        }
        map.onErrorChanged: console.log("Visteon map error:", map.errorString)
    }

    // Renderer fixture only.
    MapPolyline {
        id: testLine
        visible: surface.testRouteVisible
        path: surface.testMode ? surface.testPath : []
        line.width: 6
        line.color: "#0c73de"
        z: 1
    }
    MapPolyline {
        id: routeEdge
        visible: surface.liveRouteVisible
        path: liveLine.path
        line.width: liveLine.line.width + 6
        line.color: Theme.dark ? "#081c38" : "#0e3170"
        z: 1
    }
    MapPolyline {
        id: liveLine
        visible: surface.liveRouteVisible
        path: surface.liveRouteVisible ? surface.liveRoutePath : []
        line.width: surface.driveCamera && surface.is3D ? 13 : surface.is3D ? 10 : 7
        line.color: Theme.dark ? "#159ffd" : "#1465ea"
        z: 2
    }
    MapPolyline {
        id: routeLight
        visible: surface.liveRouteVisible
        path: liveLine.path
        line.width: surface.driveCamera && surface.is3D ? 3.5 : 2.5
        line.color: Theme.dark ? "#a1fff5" : "#78e5ff"
        opacity: 0.35 + Math.min(1, surface.mapTilt / 48) * 0.55
        z: 3
    }

    // MBUX sculpted 3D directional vehicle puck with soft forward light cone.
    Item {
        id: gpsMarker
        width: 96; height: 96
        x: isFinite(surface.markerPixel.x) ? surface.markerPixel.x - width / 2 : 0
        y: isFinite(surface.markerPixel.y) ? surface.markerPixel.y - height / 2 : 0
        visible: surface.gpsValid && mapView.map.mapReady &&
            isFinite(surface.markerPixel.x) && isFinite(surface.markerPixel.y)
        z: 3
        readonly property real tiltSquash: 1.0 - Math.min(1, surface.mapTilt / 60) * 0.24

        Rectangle {
            anchors.centerIn: parent
            width: 72; height: width * gpsMarker.tiltSquash; radius: height / 2
            color: surface.darkMap ? "#2900c2ff" : "#210066dd"
            border.color: surface.darkMap ? "#5268e4ff" : "#3a1b7aff"
            border.width: 1
        }
        Rectangle {
            anchors.centerIn: parent
            width: 42; height: width * gpsMarker.tiltSquash; radius: height / 2
            color: surface.darkMap ? "#4200ceff" : "#320a7aff"
        }
        Rectangle {
            anchors.centerIn: parent
            visible: !surface.headingValid && !isFinite(surface.effectiveHeading)
            width: 24; height: width; radius: width / 2
            color: "#1588ff"; border.width: 4; border.color: "white"
        }
        Item {
            anchors.centerIn: parent
            width: 96; height: 96
            transform: Scale { origin.x: 48; origin.y: 48; yScale: gpsMarker.tiltSquash }
            Canvas {
                anchors.centerIn: parent
                width: 96; height: 96
                visible: surface.headingValid || isFinite(surface.effectiveHeading)
                rotation: isFinite(surface.effectiveHeading) ? surface.effectiveHeading - mapView.map.bearing : 0
                Behavior on rotation {
                    RotationAnimation { duration: 155; direction: RotationAnimation.Shortest }
                }
                onPaint: {
                    var c = getContext("2d")
                    c.clearRect(0, 0, 96, 96)

                    // Subtle MBUX forward headlight/radar cone.
                    var cone = c.createLinearGradient(48, 34, 48, 2)
                    cone.addColorStop(0, "rgba(110, 232, 255, 0.42)")
                    cone.addColorStop(0.65, "rgba(64, 196, 255, 0.14)")
                    cone.addColorStop(1, "rgba(64, 196, 255, 0.0)")
                    c.beginPath()
                    c.moveTo(48, 38)
                    c.lineTo(26, 4)
                    c.quadraticCurveTo(48, 0, 70, 4)
                    c.closePath()
                    c.fillStyle = cone
                    c.fill()

                    // Sculpted dual-facet chevron.
                    c.lineJoin = "round"
                    c.beginPath()
                    c.moveTo(48, 22); c.lineTo(70, 68); c.lineTo(48, 59); c.lineTo(26, 68); c.closePath()
                    c.shadowColor = "rgba(4, 18, 42, 0.65)"; c.shadowBlur = 5; c.shadowOffsetY = 4
                    c.strokeStyle = "#0e274d"; c.lineWidth = 9; c.stroke()
                    c.shadowColor = "transparent"
                    c.strokeStyle = "#f4fbff"; c.lineWidth = 6; c.stroke()
                    c.fillStyle = "#0b3088"; c.fill()

                    var leftGrad = c.createLinearGradient(48, 22, 48, 68)
                    leftGrad.addColorStop(0, "#d4ffff")
                    leftGrad.addColorStop(0.45, "#46e0ff")
                    leftGrad.addColorStop(1, "#008ef0")
                    c.beginPath()
                    c.moveTo(48, 22); c.lineTo(48, 53); c.lineTo(26, 68); c.closePath()
                    c.fillStyle = leftGrad; c.fill()

                    var rightGrad = c.createLinearGradient(48, 22, 48, 68)
                    rightGrad.addColorStop(0, "#10c2ff")
                    rightGrad.addColorStop(1, "#0a4ae6")
                    c.beginPath()
                    c.moveTo(48, 22); c.lineTo(70, 68); c.lineTo(48, 53); c.closePath()
                    c.fillStyle = rightGrad; c.fill()
                }
            }
        }
    }

    // Unified CarPlay / MBUX Zoom + Smart 2D/3D Overview + Recenter glass stack.
    Rectangle {
        z: 4
        x: surface.width - width - 16
        y: Math.min(surface.height - height - surface.safeBottom - 14,
                    surface.safeTop + (surface.fullGuidance && surface.gpsValid ? 70 : 108))
        opacity: surface.hideTools ? 0 : 1
        Behavior on opacity { NumberAnimation { duration: 180 } }
        enabled: !surface.hideTools
        visible: opacity > 0
        width: 48
        height: controlColumn.height + 8
        radius: 24
        color: Theme.dark ? "#de0f1826" : "#e2142438"
        border.width: 1
        border.color: "#4a85b2d6"
        Column {
            id: controlColumn
            anchors.horizontalCenter: parent.horizontalCenter
            y: 4
            Item {
                width: 48; height: 44
                Text { anchors.centerIn: parent; text: "+"; color: Theme.textPrimary; font.pixelSize: 25 }
                MouseArea { anchors.fill: parent; onClicked: surface.zoomBy(1) }
            }
            Rectangle { width: 26; height: 1; anchors.horizontalCenter: parent.horizontalCenter; color: "#2e8ab8db" }
            Item {
                width: 48; height: 44
                Text { anchors.centerIn: parent; text: "\u2212"; color: Theme.textPrimary; font.pixelSize: 25 }
                MouseArea { anchors.fill: parent; onClicked: surface.zoomBy(-1) }
            }
            Rectangle { width: 26; height: 1; anchors.horizontalCenter: parent.horizontalCenter; color: "#2e8ab8db" }
            // Single-map smart 2D Overview <-> 3D Drive zoom button.
            Item {
                width: 48; height: 44
                Text {
                    anchors.centerIn: parent
                    text: surface.is3D ? "3D" : "2D"
                    color: surface.is3D ? Theme.accentGold : "#d4e6f8"
                    font.pixelSize: 13
                    font.bold: true
                }
                MouseArea {
                    anchors.fill: parent
                    enabled: mapView.map.mapReady
                    onClicked: {
                        surface.flatLock = surface.is3D
                        manualZoom.stop()
                        if (surface.is3D) {
                            surface.easeZoom(surface.flatZoom)
                        } else {
                            var targetZ = surface.routeView ? surface.guidanceZoom
                                : (surface.driveCamera ? surface.driveZoom : surface.cityZoom)
                            surface.easeZoom(targetZ)
                            Qt.callLater(surface.aimCamera)
                        }
                    }
                }
            }
            Rectangle { width: 26; height: 1; anchors.horizontalCenter: parent.horizontalCenter; color: "#2e8ab8db" }
            Item {
                width: 48; height: 44
                opacity: surface.gpsValid ? 1 : 0.45
                CockpitIcon {
                    anchors.centerIn: parent; width: 20; height: 20; kind: "recenter"
                    ink: surface.followGps && surface.gpsValid ? Theme.accentGold : Theme.icon
                }
                MouseArea {
                    anchors.fill: parent
                    enabled: surface.gpsValid && mapView.map.mapReady
                    onClicked: {
                        if (surface.pinned) surface.clearPin()
                        surface.resumeFollow()
                    }
                }
            }
        }
    }

    Rectangle {
        z: 2
        anchors.left: parent.left; anchors.leftMargin: 10
        anchors.bottom: parent.bottom; anchors.bottomMargin: surface.safeBottom + 8
        Behavior on anchors.bottomMargin { NumberAnimation { duration: 220; easing.type: Easing.OutCubic } }
        width: credit.implicitWidth + 12; height: 20; radius: 4
        color: surface.darkMap ? "#c8131d2d" : "#e6ffffff"
        Text {
            id: credit
            anchors.centerIn: parent
            font.pixelSize: 10
            color: surface.darkMap ? "#b9d0e6" : "#253541"
            text: "OpenFreeMap | \u00a9 OpenMapTiles | \u00a9 OpenStreetMap contributors"
        }
    }
}