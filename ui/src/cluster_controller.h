#ifndef CLUSTER_CONTROLLER_H
#define CLUSTER_CONTROLLER_H

#include <QObject>
#include <QTimer>
#include <QJsonObject>
#include <QVariant>
#include <QtNumeric>
#include <cmath>
#include "websocket_client.h"

class ClusterController : public QObject {
    Q_OBJECT

    Q_PROPERTY(bool backendConnected READ backendConnected NOTIFY backendConnectionChanged)
    Q_PROPERTY(QVariantMap destination READ destination NOTIFY destinationChanged)
    Q_PROPERTY(QVariantMap voice READ voice NOTIFY voiceChanged)
    Q_PROPERTY(QVariantMap telephony READ telephony NOTIFY telephonyChanged)
    Q_PROPERTY(QVariantMap bluetoothStatus READ bluetoothStatus NOTIFY bluetoothStatusChanged)

    // Dynamic Vehicle Telemetry Properties
    Q_PROPERTY(double speed READ speed NOTIFY telemetryChanged)
    Q_PROPERTY(int rpm READ rpm NOTIFY telemetryChanged)
    Q_PROPERTY(QString gear READ gear NOTIFY telemetryChanged)
    Q_PROPERTY(QString driveMode READ driveMode NOTIFY telemetryChanged)
    Q_PROPERTY(double fuel READ fuel NOTIFY telemetryChanged)
    Q_PROPERTY(bool boardReporting READ boardReporting NOTIFY telemetryChanged)
    Q_PROPERTY(bool sensorValid READ sensorValid NOTIFY telemetryChanged)
    Q_PROPERTY(double rawFuel READ rawFuel NOTIFY telemetryChanged)
    Q_PROPERTY(int rangeKm READ rangeKm NOTIFY telemetryChanged)
    Q_PROPERTY(double battery READ battery NOTIFY telemetryChanged)
    Q_PROPERTY(double batteryPercent READ batteryPercent NOTIFY telemetryChanged)
    // Temperature sensor in °C (backend field "temperature_c"); NaN when not sent.
    Q_PROPERTY(double temperature READ temperature NOTIFY telemetryChanged)
    Q_PROPERTY(bool temperatureHigh READ temperatureHigh NOTIFY telemetryChanged)
    Q_PROPERTY(int coolantTemp READ coolantTemp NOTIFY telemetryChanged)
    Q_PROPERTY(int ambientTemp READ ambientTemp NOTIFY telemetryChanged)
    Q_PROPERTY(double tripA READ tripA NOTIFY telemetryChanged)
    Q_PROPERTY(int odometer READ odometer NOTIFY telemetryChanged)
    Q_PROPERTY(QString clockTime READ clockTime NOTIFY telemetryChanged)

    // Tell-Tale Statuses
    Q_PROPERTY(bool headlights READ headlights NOTIFY telemetryChanged)
    Q_PROPERTY(bool lowFuel READ lowFuel NOTIFY telemetryChanged)
    Q_PROPERTY(bool batteryFault READ batteryFault NOTIFY telemetryChanged)
    Q_PROPERTY(bool idsSecure READ idsSecure NOTIFY telemetryChanged)
    Q_PROPERTY(bool bleConnected READ bleConnected NOTIFY telemetryChanged)

    // Turn-by-Turn Navigation
    Q_PROPERTY(double mapKmh READ mapKmh NOTIFY navigationChanged)
    Q_PROPERTY(QJsonObject driveInfo READ driveInfo NOTIFY navigationChanged)
    Q_PROPERTY(QString navManeuver READ navManeuver NOTIFY navigationChanged)
    Q_PROPERTY(QString navDistance READ navDistance NOTIFY navigationChanged)
    Q_PROPERTY(QString navStreet READ navStreet NOTIFY navigationChanged)
    Q_PROPERTY(QString navEta READ navEta NOTIFY navigationChanged)
    Q_PROPERTY(QString navRemaining READ navRemaining NOTIFY navigationChanged)
    Q_PROPERTY(QString navStatus READ navStatus NOTIFY navigationChanged)
    Q_PROPERTY(bool navigationReady READ navigationReady NOTIFY navigationChanged)
    Q_PROPERTY(bool positionValid READ positionValid NOTIFY navigationChanged)
    Q_PROPERTY(bool routeReady READ routeReady NOTIFY navigationChanged)
    Q_PROPERTY(QString routeId READ routeId NOTIFY navigationChanged)
    Q_PROPERTY(QString geometryRouteId READ geometryRouteId NOTIFY routeGeometryChanged)
    Q_PROPERTY(QVariantList routePoints READ routePoints NOTIFY routeGeometryChanged)
    Q_PROPERTY(double latitude READ latitude NOTIFY navigationChanged)
    Q_PROPERTY(double longitude READ longitude NOTIFY navigationChanged)
    Q_PROPERTY(double heading READ heading NOTIFY navigationChanged)

    // Media
    Q_PROPERTY(QString mediaTitle READ mediaTitle NOTIFY telemetryChanged)
    Q_PROPERTY(QString mediaArtist READ mediaArtist NOTIFY telemetryChanged)
    Q_PROPERTY(bool mediaPlaying READ mediaPlaying NOTIFY telemetryChanged)

    // Intrusion Detection System
    Q_PROPERTY(QString idsStatus READ idsStatus NOTIFY telemetryChanged)
    Q_PROPERTY(QString idsThreatLevel READ idsThreatLevel NOTIFY telemetryChanged)
    Q_PROPERTY(int idsFlaggedCount READ idsFlaggedCount NOTIFY telemetryChanged)
    Q_PROPERTY(int idsTotalPackets READ idsTotalPackets NOTIFY telemetryChanged)

    // Phase 3 Emergency Visual Takeover (<50ms)
    Q_PROPERTY(bool emergencyActive READ emergencyActive NOTIFY emergencyChanged)
    Q_PROPERTY(QString emergencyMessage READ emergencyMessage NOTIFY emergencyChanged)

public:
    Q_INVOKABLE void destinationRequest(const QString &query, const QString &search, int index);
    Q_INVOKABLE void approveSync(int code);
    Q_INVOKABLE void endGuidance();
    Q_INVOKABLE void setVoiceMuted(bool muted);
    QVariantMap voice() const { return m_voice.toVariantMap(); }
    QVariantMap destination() const { return m_destination.toVariantMap(); }
    QVariantMap telephony() const { return m_telephony.toVariantMap(); }
    Q_INVOKABLE void dialNumber(const QString &number, const QString &target);
    Q_INVOKABLE void requestCallAction(const QString &path, const QString &action);
    Q_INVOKABLE void setCallAudioMode(const QString &mode);
    explicit ClusterController(QObject *parent = nullptr);

    bool backendConnected() const { return m_backendConnected; }
    QVariantMap bluetoothStatus() const { return m_bluetoothStatus; }
    Q_INVOKABLE void beginPhonePairing();
    Q_INVOKABLE void beginSpeakerScan();
    Q_INVOKABLE void pairSpeaker(const QString &address);
    Q_INVOKABLE void pairPhone(const QString &address);
    Q_INVOKABLE void forgetDevice(const QString &address);
    Q_INVOKABLE void closePhonePairing();
    Q_INVOKABLE void confirmPhonePairing(const QString &token, bool accept);
    Q_INVOKABLE void selectAudioDevice(const QString &address, bool output);
    Q_INVOKABLE void selectAudioOutput(const QString &mode);
    Q_INVOKABLE void setSpeakerVolume(int percent);
    Q_INVOKABLE void setSpeakerMute(bool mute);
    Q_INVOKABLE void controlMedia(const QString &method, const QString &address);
    Q_INVOKABLE void requestVoiceListen();
    Q_INVOKABLE void seekMedia(qint64 positionMs, const QString &address);
    Q_INVOKABLE void selectNavigationPhone(const QString &address);
    double speed() const { return m_speed; }
    int rpm() const { return m_rpm; }
    QString gear() const { return m_gear; }
    QString driveMode() const { return m_driveMode; }
    bool boardReporting() const { return m_backendConnected && !m_sensorValid && !m_board.isEmpty(); }
    double fuel() const { return boardReporting() ? m_board.value("fuel").toDouble(qQNaN()) : m_fuel; }
    bool sensorValid() const { return m_sensorValid; }
    double rawFuel() const { return m_rawFuel; }
    int rangeKm() const { return m_rangeKm; }
    double battery() const { return m_battery; }
    double batteryPercent() const { return boardReporting() ? m_board.value("percent").toDouble(qQNaN()) : m_batteryPercent; }
    double temperature() const { return boardReporting() ? m_board.value("temperature").toDouble(qQNaN()) : m_temperature; }
    bool temperatureHigh() const { return std::isfinite(temperature()) && temperature() >= kTemperatureHighC; }
    static constexpr double kTemperatureHighC = 60.0;
    int coolantTemp() const { return m_coolantTemp; }
    int ambientTemp() const { return m_ambientTemp; }
    double tripA() const { return m_tripA; }
    int odometer() const { return m_odometer; }
    QString clockTime() const { return m_clockTime; }

    bool headlights() const { return m_headlights; }
    bool lowFuel() const { return boardReporting() ? fuel() < 15.0 : m_lowFuel; }
    bool batteryFault() const { return boardReporting() ? batteryPercent() < 15.0 : m_batteryFault; }
    bool idsSecure() const { return m_idsSecure; }
    bool bleConnected() const { return m_bleConnected; }

    double mapKmh() const { return m_positionValid ? m_position.value("speed_kmh").toDouble(-1) : -1; }
    QJsonObject driveInfo() const {
        if (!m_navigationReady) return {};
        const auto nav = m_bleSnapshot.value("navigation").toObject();
        if (m_routeReady && nav.contains("route_id") && nav.value("route_id").toString()!=m_routeId) return {};
        return nav;
    }
    QString navManeuver() const { return m_navManeuver; }
    QString navDistance() const { return m_navDistance; }
    QString navStreet() const { return m_navStreet; }
    QString navEta() const { return m_navEta; }
    QString navRemaining() const { return m_navRemaining; }
    QString navStatus() const { return m_navStatus; }
    bool navigationReady() const { return m_navigationReady; }
    bool positionValid() const { return m_positionValid; }
    bool routeReady() const { return m_routeReady; }
    QString routeId() const { return m_routeId; }
    QString geometryRouteId() const { return m_geometryRouteId; }
    QVariantList routePoints() const { return m_routePoints; }
    double latitude() const { return m_position.value("latitude").toDouble(qQNaN()); }
    double longitude() const { return m_position.value("longitude").toDouble(qQNaN()); }
    double heading() const { return m_position.value("heading").toDouble(qQNaN()); }

    QString mediaTitle() const { return m_mediaTitle; }
    QString mediaArtist() const { return m_mediaArtist; }
    bool mediaPlaying() const { return m_mediaPlaying; }

    QString idsStatus() const { return m_idsStatus; }
    QString idsThreatLevel() const { return m_idsThreatLevel; }
    int idsFlaggedCount() const { return m_idsFlaggedCount; }
    int idsTotalPackets() const { return m_idsTotalPackets; }

    bool emergencyActive() const { return m_emergencyActive; }
    QString emergencyMessage() const { return m_emergencyMessage; }

    Q_INVOKABLE void setDriveMode(const QString &mode);
    Q_INVOKABLE void toggleMedia();
    Q_INVOKABLE void resetIds();
    Q_INVOKABLE void triggerTestAttack(const QString &type);

signals:
    void destinationChanged();
    void voiceChanged();
    void telephonyChanged();
    void backendConnectionChanged();
    void bluetoothStatusChanged();
    void telemetryChanged();
    void navigationChanged();
    void routeGeometryChanged();
    void emergencyChanged();

private slots:
    void handleTelemetry(const QJsonObject &data);

private:
    QJsonObject m_destination;
    QJsonObject m_voice;
    QJsonObject m_telephony;
    WebSocketClient *m_wsClient;
    bool m_backendConnected = false;
    QVariantMap m_bluetoothStatus;
    QJsonObject m_board;
    bool m_sensorValid = false;
    QTimer m_sensorWatchdog;
    QTimer m_navigationWatchdog;
    void updateNavigation(const QJsonObject &ble);
    QJsonObject m_bleSnapshot;
    QJsonObject m_position;
    bool m_navigationReady = false;
    bool m_positionValid = false;
    bool m_routeReady = false;
    QString m_routeId;
    QString m_geometryRouteId;
    QVariantList m_routePoints;
    void updateRouteGeometry(const QJsonObject &route);
    QString m_navEta;
    QString m_navRemaining;
    QString m_navStatus = QStringLiteral("PHONE DISCONNECTED");

    double m_speed;
    int m_rpm;
    QString m_gear;
    QString m_driveMode;
    double m_fuel;
    double m_rawFuel;
    int m_rangeKm;
    double m_battery;
    double m_batteryPercent; // NaN when the backend has no measured SOC value
    double m_temperature = qQNaN();
    int m_coolantTemp;
    int m_ambientTemp;
    double m_tripA;
    int m_odometer;
    QString m_clockTime;

    bool m_headlights;
    bool m_lowFuel;
    bool m_batteryFault;
    bool m_idsSecure;
    bool m_bleConnected;

    QString m_navManeuver;
    QString m_navDistance;
    QString m_navStreet;

    QString m_mediaTitle;
    QString m_mediaArtist;
    bool m_mediaPlaying;

    QString m_idsStatus;
    QString m_idsThreatLevel;
    int m_idsFlaggedCount;
    int m_idsTotalPackets;

    bool m_emergencyActive;
    QString m_emergencyMessage;
};

#endif // CLUSTER_CONTROLLER_H
