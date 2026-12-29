#include "cluster_controller.h"
#include <QCoreApplication>
#include <QJsonDocument>
#include <QProcess>
#include <QTimer>
#include <QSaveFile>
#include <QJsonValue>
#include <QJsonArray>
#include <QVariant>
#include <cmath>

ClusterController::ClusterController(QObject *parent)
    : QObject(parent),
      m_speed(0.0),
      m_rpm(0),
      m_gear("P"),
      m_driveMode("COMFORT"),
      m_fuel(65.0),
      m_rawFuel(65.0),
      m_rangeKm(-1),
      m_battery(12.60),
      m_batteryPercent(qQNaN()),
      m_coolantTemp(90),
      m_ambientTemp(23),
      m_tripA(48.2),
      m_odometer(12450),
      m_clockTime("10:45:00"),
      m_headlights(true),
      m_lowFuel(false),
      m_batteryFault(false),
      m_idsSecure(true),
      m_bleConnected(false),
      m_navManeuver(),
      m_navDistance(),
      m_navStreet(),
      m_mediaTitle(),
      m_mediaArtist(),
      m_mediaPlaying(false),
      m_idsStatus("SECURE"),
      m_idsThreatLevel("LOW"),
      m_idsFlaggedCount(0),
      m_idsTotalPackets(0),
      m_emergencyActive(false),
      m_emergencyMessage("")
{
    m_wsClient = new WebSocketClient(QUrl("ws://127.0.0.1:8765"), this);
    connect(m_wsClient, &WebSocketClient::telemetryReceived, this, &ClusterController::handleTelemetry);
    m_sensorWatchdog.setSingleShot(true);
    connect(&m_sensorWatchdog, &QTimer::timeout, this, [this]() {
        handleTelemetry(QJsonObject{{"sensor_valid", false}});
    });
    m_navigationWatchdog.setSingleShot(true);
    connect(&m_navigationWatchdog, &QTimer::timeout, this, [this]() {
        updateNavigation(QJsonObject{});
        emit telemetryChanged();
    });
    connect(m_wsClient, &WebSocketClient::connectionStatusChanged,
            this, [this](bool connected) {
        if (m_backendConnected != connected) {
            m_backendConnected = connected;
            emit backendConnectionChanged();
        }
        if (!connected)
            handleTelemetry(QJsonObject{{"sensor_valid", false},
                                        {"ble", QJsonObject{}},
                                        {"route_update", QJsonObject{}},
                                        {"telephony", QJsonObject{}},
                                        {"bluetooth", QJsonObject{}}});
    });
    m_wsClient->start();
}

namespace {
QString formatDistance(const QJsonValue &value)
{
    if (!value.isDouble() || !std::isfinite(value.toDouble()) ||
        value.toDouble() < 0)
        return {};
    const double metres = value.toDouble();
    if (metres < 1000)
        return QString::number(qRound(metres)) + QStringLiteral(" m");
    return QString::number(metres / 1000.0, 'f', 1) + QStringLiteral(" km");
}

QString formatEta(const QJsonValue &value)
{
    if (!value.isDouble() || !std::isfinite(value.toDouble()) ||
        value.toDouble() < 0 || value.toDouble() > 1e8)
        return {};
    const qint64 minutes = qint64(std::ceil(value.toDouble() / 60.0));
    if (minutes < 60)
        return QString::number(minutes) + QStringLiteral(" min");
    return QStringLiteral("%1 h %2 min").arg(minutes / 60).arg(minutes % 60);
}

QString maneuverIcon(const QString &value)
{
    const QString s = value.trimmed().toLower();
    if (s == "turn_left" || s == "left") return QStringLiteral("left");
    if (s == "turn_right" || s == "right") return QStringLiteral("right");
    if (s == "straight" || s == "continue") return QStringLiteral("straight");
    if (s == "uturn" || s == "u_turn") return QStringLiteral("uturn");
    if (s == "roundabout") return QStringLiteral("roundabout");
    // Unknown or unagreed maneuvers must never become straight arrows.
    return {};
}
}

void ClusterController::updateNavigation(const QJsonObject &ble)
{
    const bool connected = ble.value("connected").toBool();
    if (connected)
        m_navigationWatchdog.start(2000);
    else
        m_navigationWatchdog.stop();

    if (ble == m_bleSnapshot && connected == m_bleConnected)
        return;
    m_bleSnapshot = ble;
    m_bleConnected = connected;

    const auto position = ble.value("position").toObject();
    m_positionValid = connected && ble.value("position_valid").toBool() &&
        position.value("latitude").isDouble() && position.value("longitude").isDouble();
    m_position = m_positionValid ? position : QJsonObject{};

    const auto nav = ble.value("navigation").toObject();
    const bool navValid = connected && ble.value("navigation_valid").toBool();
    m_navigationReady = navValid && ble.value("navigation_ready").toBool() &&
        nav.value("active").toBool();
    m_routeReady = m_navigationReady && ble.value("route_ready").toBool() &&
        !ble.value("route_id").toString().isEmpty();
    m_routeId = m_routeReady ? ble.value("route_id").toString() : QString{};
    m_navManeuver.clear();
    m_navDistance.clear();
    m_navStreet.clear();
    m_navEta.clear();
    m_navRemaining.clear();
    if (!connected)
        m_navStatus = QStringLiteral("PHONE DISCONNECTED");
    else if (!navValid)
        m_navStatus = QStringLiteral("WAITING FOR NAVIGATION");
    else if (!m_navigationReady)
        m_navStatus = QStringLiteral("NO ACTIVE NAVIGATION");
    else {
        m_navManeuver = maneuverIcon(nav.value("maneuver").toString());
        m_navDistance = formatDistance(nav.value("distance_m"));
        m_navStreet = nav.value("street").toString().simplified();
        m_navEta = formatEta(nav.value("remaining_time_s"));
        m_navRemaining = formatDistance(nav.value("remaining_m"));
        m_navStatus = m_navManeuver.isEmpty()
            ? QStringLiteral("MANEUVER UNAVAILABLE") : QStringLiteral("NAVIGATION ACTIVE");
    }
    emit navigationChanged();
}

void ClusterController::updateRouteGeometry(const QJsonObject &route)
{
    QString id = route.value("route_id").toString();
    const QJsonArray points = route.value("points").toArray();
    QVariantList validated;
    if (!id.isEmpty() && id.size() <= 128 && points.size() >= 2 && points.size() <= 32768) {
        validated.reserve(points.size());
        for (const auto &value : points) {
            const auto pair = value.toArray();
            if (pair.size() != 2 || !pair.at(0).isDouble() || !pair.at(1).isDouble()) {
                validated.clear();
                break;
            }
            const double lat = pair.at(0).toDouble(), lon = pair.at(1).toDouble();
            if (!std::isfinite(lat) || !std::isfinite(lon) ||
                    std::abs(lat) > 90 || std::abs(lon) > 180) {
                validated.clear();
                break;
            }
            validated.append(QVariantMap{{"latitude", lat}, {"longitude", lon}});
        }
    }
    if (validated.size() < 2) {
        validated.clear();
        id.clear();
    }
    if (id == m_geometryRouteId && validated == m_routePoints)
        return;
    m_geometryRouteId = id;
    m_routePoints = validated;
    emit routeGeometryChanged();
}

void ClusterController::forgetDevice(const QString &address) {
    m_wsClient->sendCommand(QJsonObject{{"action", "FORGET_DEVICE"}, {"address", address}});
}
void ClusterController::beginSpeakerScan() {
    m_wsClient->sendCommand(QJsonObject{{"action", "BEGIN_SPEAKER_SCAN"}});
}
void ClusterController::pairSpeaker(const QString &address) {
    m_wsClient->sendCommand(QJsonObject{{"action", "PAIR_SPEAKER"}, {"address", address}});
}
void ClusterController::beginPhonePairing() {
    m_wsClient->sendCommand(QJsonObject{{"action", "BEGIN_PHONE_PAIRING"}});
}
void ClusterController::closePhonePairing() {
    m_wsClient->sendCommand(QJsonObject{{"action", "CLOSE_PHONE_PAIRING"}});
}
void ClusterController::confirmPhonePairing(const QString &token, bool accept) {
    m_wsClient->sendCommand(QJsonObject{{"action", "CONFIRM_PHONE_PAIRING"}, {"token", token}, {"accept", accept}});
}
void ClusterController::selectAudioDevice(const QString &address, bool output) {
    m_wsClient->sendCommand(QJsonObject{{"action", output ? "SELECT_AUDIO_SPEAKER" : "SELECT_MUSIC_PHONE"}, {"address", address}});
}
// AI Mic "output" card: switch the Pi between AUX jack and Bluetooth speaker.
void ClusterController::selectAudioOutput(const QString &mode) {
    if (mode == "aux" || mode == "bluetooth")
        m_wsClient->sendCommand(QJsonObject{{"action", "SET_AUDIO_OUTPUT"}, {"mode", mode}});
}
void ClusterController::setSpeakerVolume(int percent) {
    if (percent >= 0 && percent <= 100)
        m_wsClient->sendCommand(QJsonObject{{"action", "SET_SPEAKER_VOLUME"}, {"percent", percent}});
}
void ClusterController::controlMedia(const QString &method, const QString &address) {
    if ((method == "Play" || method == "Pause" || method == "Next" || method == "Previous") && !address.isEmpty())
        m_wsClient->sendCommand(QJsonObject{{"action", "MEDIA_CONTROL"}, {"method", method}, {"address", address}});
}
// Not in the Pi backend yet: it must add SEEK_MEDIA for this to move the song.
void ClusterController::seekMedia(qint64 positionMs, const QString &address) {
    if (positionMs >= 0 && !address.isEmpty())
        m_wsClient->sendCommand(QJsonObject{{"action", "SEEK_MEDIA"}, {"position_ms", positionMs}, {"address", address}});
}
void ClusterController::setSpeakerMute(bool mute) {
    m_wsClient->sendCommand(QJsonObject{{"action", "SET_SPEAKER_MUTE"}, {"muted", mute}});
}
void ClusterController::selectNavigationPhone(const QString &address) {
    m_wsClient->sendCommand(QJsonObject{{"action", "SELECT_NAVIGATION_PHONE"}, {"address", address}});
}

void ClusterController::dialNumber(const QString &number, const QString &target) {
    if (backendConnected()) m_wsClient->sendCommand(QJsonObject{{"action", "DIAL_NUMBER"}, {"number", number}, {"target", target}});
}
void ClusterController::requestCallAction(const QString &path, const QString &action)
{
    const auto call = m_telephony.value("active_call").toObject();
    if (!m_backendConnected || !m_telephony.value("available").toBool()
            || !m_telephony.value("has_active_call").toBool()
            || path.isEmpty() || path != call.value("path").toString())
        return;
    const QString state = call.value("state").toString();
    const bool ringing = state == "incoming" || state == "waiting";
    const bool ongoing = state == "active" || state == "held" || state == "dialing" || state == "alerting";
    if ((ringing && (action == "ANSWER_CALL" || action == "REJECT_CALL"))
            || (ongoing && action == "HANGUP_CALL"))
        m_wsClient->sendCommand(QJsonObject{{"action", action}});
}

void ClusterController::setCallAudioMode(const QString &mode)
{
    if (m_backendConnected && m_telephony.value("available").toBool()
            && (mode == "phone" || (mode == "handsfree" && m_telephony.value("mic_available").toBool())))
        m_wsClient->sendCommand(QJsonObject{{"action", "SET_CALL_AUDIO_MODE"}, {"mode", mode}});
}

void ClusterController::destinationRequest(const QString &query, const QString &search, int index) {
    if (backendConnected()) m_wsClient->sendCommand(QJsonObject{{"action","DESTINATION"},{"query",query},{"search",search},{"index",index}});
}
void ClusterController::approveSync(int code) {
    if (backendConnected() && code>=100000 && code==m_destination.value("compareCode").toInt())
        m_wsClient->sendCommand(QJsonObject{{"action","APPROVE_SYNC"},{"code",code}});
}
void ClusterController::endGuidance() {
    if (backendConnected() && m_destination.value("syncReady").toBool())
        m_wsClient->sendCommand(QJsonObject{{"action","END_GUIDANCE"}});
}
void ClusterController::setVoiceMuted(bool muted) {
    if (backendConnected()) m_wsClient->sendCommand(QJsonObject{{"action","SET_VOICE_MUTED"},{"muted",muted}});
}
void ClusterController::requestVoiceListen() {
    if (backendConnected()) m_wsClient->sendCommand(QJsonObject{{"action","VOICE_LISTEN"}});
}
void ClusterController::handleTelemetry(const QJsonObject &data) {
    const auto destination = data.value("destination").toObject();
    if (m_destination != destination) { m_destination = destination; emit destinationChanged(); }

    // AI Mic state from the Pi backend (busy, status).
    const auto voice = data.value("voice").toObject();
    if (m_voice != voice) { m_voice = voice; emit voiceChanged(); }

    if (data.contains("telephony")) {
        const auto snapshot = data.value("telephony").toObject();
        if (snapshot != m_telephony) {
            m_telephony = snapshot;
            emit telephonyChanged();
        }
    }
    if (data.contains("bluetooth")) {
        const auto value = data.value("bluetooth").toObject().toVariantMap();
        if (value != m_bluetoothStatus) {
            m_bluetoothStatus = value;
            emit bluetoothStatusChanged();
        }
    }
    if (data.contains("sensor_valid")) {
        m_sensorValid = data["sensor_valid"].toBool()
            && data["fuel"].isDouble()
            && data["battery"].isDouble();   // fuel_raw is optional (BLE text sensor does not send it)
        m_board = {};
        if (!m_sensorValid && data.value("sensor_source")=="ble-partial") {
            if (data.value("fuel").isDouble()) m_board["fuel"]=data.value("fuel");
            if (data.value("battery_percent").isDouble()) m_board["percent"]=data.value("battery_percent");
            if (data.value("temperature_c").isDouble()) m_board["temperature"]=data.value("temperature_c");
        }
        if (m_sensorValid || !m_board.isEmpty())
            m_sensorWatchdog.start(2000);
        else
            m_sensorWatchdog.stop();
    }
    if (data.contains("speed")) m_speed = data["speed"].toDouble();
    if (data.contains("rpm")) m_rpm = data["rpm"].toInt();
    if (data.contains("gear")) m_gear = data["gear"].toString();
    if (data.contains("drive_mode")) m_driveMode = data["drive_mode"].toString();
    if (data.contains("fuel")) m_fuel = data["fuel"].toDouble();
    if (data.contains("fuel_raw")) m_rawFuel = data["fuel_raw"].toDouble();
    if (data.contains("range_km")) m_rangeKm = data["range_km"].toInt();
    if (data.contains("battery")) m_battery = data["battery"].toDouble();
    // Battery state-of-charge is optional. Never derive it from bench voltage.
    // Missing, malformed or out-of-range backend values are shown as unavailable.
    m_batteryPercent = qQNaN();
    if (data.contains("battery_percent") && data.value("battery_percent").isDouble()) {
        const double percent = data.value("battery_percent").toDouble();
        if (std::isfinite(percent) && percent >= 0.0 && percent <= 100.0)
            m_batteryPercent = percent;
    }
    // Temperature sensor (°C), optional like battery_percent.
    m_temperature = qQNaN();
    if (data.contains("temperature_c") && data.value("temperature_c").isDouble()) {
        const double celsius = data.value("temperature_c").toDouble();
        if (std::isfinite(celsius) && celsius >= -40.0 && celsius <= 150.0)
            m_temperature = celsius;
    }
    if (data.contains("coolant_temp")) m_coolantTemp = data["coolant_temp"].toInt();
    if (data.contains("ambient_temp")) m_ambientTemp = data["ambient_temp"].toInt();
    if (data.contains("trip_a")) m_tripA = data["trip_a"].toDouble();
    if (data.contains("odometer")) m_odometer = data["odometer"].toInt();
    if (data.contains("clock")) m_clockTime = data["clock"].toString();

    // Tell-Tales
    if (data.contains("tell_tales")) {
        QJsonObject tt = data["tell_tales"].toObject();
        m_headlights = tt["headlights"].toBool();
        m_lowFuel = tt["low_fuel"].toBool();
        m_batteryFault = tt["battery_fault"].toBool();
        m_idsSecure = tt["ids_secure"].toBool();
    }

    // Route updates are deltas; a missing field does not clear the cache.
    // The navigation snapshot independently gates whether it may be displayed.
    if (data.contains("route_update"))
        updateRouteGeometry(data.value("route_update").toObject());
    // Authoritative navigation snapshot from the native backend.
    if (data.contains("ble"))
        updateNavigation(data.value("ble").toObject());

    // Media
    if (data.contains("media")) {
        QJsonObject media = data["media"].toObject();
        m_mediaTitle = media["title"].toString();
        m_mediaArtist = media["artist"].toString();
        m_mediaPlaying = media["playing"].toBool();
    }

    // Intrusion Detection System
    if (data.contains("ids")) {
        QJsonObject ids = data["ids"].toObject();
        m_idsStatus = ids["status"].toString();
        m_idsThreatLevel = ids["threat_level"].toString();
        m_idsFlaggedCount = ids["flagged_packets"].toInt();
        m_idsTotalPackets = ids["total_packets"].toInt();
    }

    m_lowFuel = m_sensorValid && m_fuel < 15.0;
    const bool lowVoltage = m_sensorValid && m_battery < 11.5;
    m_batteryFault = lowVoltage || (m_sensorValid && std::isfinite(m_batteryPercent) && m_batteryPercent < 15.0);
    // Phase 3 Visual Takeover: Critical Alerts (<50ms trigger)
    bool newEmergency = false;
    QString alertMsg = "";

    if (m_idsStatus == "INTRUSION_DETECTED") {
        newEmergency = true;
        alertMsg = "SECURITY INTRUSION DETECTED — CAN BUS SPOOFING / FLOODING";
    } else if (lowVoltage) {
        newEmergency = true;
        alertMsg = QString("CRITICAL BATTERY VOLTAGE LOW: %1V — ELECTRICAL SYSTEM FAULT").arg(m_battery, 0, 'f', 2);
    } else if (m_batteryFault) {
        newEmergency = true;
        alertMsg = QString("LOW BATTERY: %1%").arg(m_batteryPercent, 0, 'f', 0);
    } else if (temperatureHigh()) {
        newEmergency = true;
        alertMsg = QString("HIGH TEMPERATURE: %1 °C").arg(m_temperature, 0, 'f', 0);
    } else if (m_sensorValid && m_fuel < 15.0) {
        newEmergency = true;
        alertMsg = QString("CRITICAL LOW FUEL LEVEL: %1% — REFUEL IMMEDIATELY").arg(m_fuel, 0, 'f', 1);
    }

    if (newEmergency != m_emergencyActive || alertMsg != m_emergencyMessage) {
        m_emergencyActive = newEmergency;
        m_emergencyMessage = alertMsg;
        emit emergencyChanged();
    }

    emit telemetryChanged();
}

void ClusterController::setDriveMode(const QString &mode) {
    QJsonObject cmd;
    cmd["action"] = "SET_DRIVE_MODE";
    cmd["mode"] = mode;
    m_wsClient->sendCommand(cmd);
}

void ClusterController::toggleMedia() {
    QJsonObject cmd;
    cmd["action"] = "MEDIA_CONTROL";
    cmd["command"] = "PLAY_PAUSE";
    m_wsClient->sendCommand(cmd);
}

void ClusterController::resetIds() {
    QJsonObject cmd;
    cmd["action"] = "RESET_IDS";
    m_wsClient->sendCommand(cmd);
}

void ClusterController::triggerTestAttack(const QString &type) {
    QJsonObject cmd;
    cmd["action"] = "INJECT_CAN_ATTACK";
    cmd["type"] = type;
    m_wsClient->sendCommand(cmd);
}

void ClusterController::pairPhone(const QString &address) {
    m_wsClient->sendCommand(
        QJsonObject{{"action", "PAIR_PHONE"},
                    {"address", address}});
}
