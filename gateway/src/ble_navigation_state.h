#pragma once

#include <QDateTime>
#include <QElapsedTimer>
#include <QFile>
#include <QJsonArray>
#include <QJsonObject>
#include <QProcess>
#include <QStringList>
#include <cmath>
#include "ble_json_schema.h"

// Local, volatile navigation state. Never persisted or logged.
class BleNavigationState {
public:
    void clear() { *this = BleNavigationState{}; }

    bool accept(quint8 type, const QJsonObject &data)
    {
        QString reason;
        if (!BleJsonSchema::validate(type, data, reason))
            return false;
        if (type == 3) {
            // The schema already validates the encoded geometry. Decode once
            // for local delivery, not on every heartbeat.
            QList<RoutePoint> decoded;
            if (!Polyline6::decode(data.value("geometry").toString(), decoded))
                return false;
            QJsonArray points;
            for (const auto &point : decoded)
                points.append(QJsonArray{point.latitude, point.longitude});
            route = QJsonObject{{"route_id", data.value("route_id")},
                                {"points", points}};
            return true;
        }
        if (type != 1 && type != 2)
            return false;

        // Anchor phone timestamps to the Pi's monotonic clock per session so
        // offline cold boots without NTP/RTC never reject valid phone packets.
        const qint64 now = QDateTime::currentMSecsSinceEpoch();
        const double stamp = data.value("timestamp_ms").toDouble();
        if (!std::isfinite(stamp) || stamp < 1577836800000.0 || stamp > 4102444800000.0)
            return false;
        if (sessionClock.isValid()) {
            const double expected = sessionStampMs + double(sessionClock.elapsed());
            if (stamp < expected - 30000.0 || stamp > expected + 30000.0)
                return false;
        }
        const double seq = data.value("sequence").toDouble();
        double &last = type == 1 ? positionSequence : navigationSequence;
        if (seq <= last)
            return false;
        if (type == 2 && (data.value("route_id").toString().size() > 128 ||
                          data.value("street").toString().size() > 512 ||
                          data.value("maneuver").toString().size() > 64))
            return false;

        sessionStampMs = stamp;
        sessionClock.start();
        if (!clockSynced && std::abs(stamp - double(now)) > 5000.0) {
            clockSynced = true;
            syncSystemClock(stamp);
        }

        last = seq;
        if (type == 1) {
            position = select(data, {"latitude", "longitude", "heading",
                "speed_kmh", "accuracy_m", "sequence", "timestamp_ms"});
            positionAge.start();
        } else {
            navigation = select(data, {"active", "route_id", "maneuver", "street",
                "distance_m", "remaining_m", "remaining_time_s", "sequence", "timestamp_ms"});
            navigationAge.start();
            if (!data.value("active").toBool()) {
                route = QJsonObject{};
                navigation = select(data, {"active", "sequence", "timestamp_ms"});
            }
        }
        return true;
    }

    QJsonObject snapshot(bool connected) const
    {
        const bool pos = connected && positionAge.isValid() && positionAge.elapsed() < 5000;
        const bool nav = connected && navigationAge.isValid() && navigationAge.elapsed() < 5000;
        const bool active = nav && navigation.value("active").toBool();
        const bool routeReady = active && !route.isEmpty() &&
            route.value("route_id") == navigation.value("route_id");
        QJsonObject out{{"position_valid", pos}, {"navigation_valid", nav},
            {"navigation_ready", active}, {"route_ready", routeReady}};
        if (pos) out.insert("position", position);
        if (nav) out.insert("navigation", navigation);
        // Geometry is retained in RAM, not repeated in the 20 Hz heartbeat.
        if (routeReady) out.insert("route_id", route.value("route_id"));
        return out;
    }

    // Use the same snapshot that will be sent to the UI; no second age check.
    QJsonObject routeForSnapshot(const QJsonObject &snapshot) const
    {
        if (!snapshot.value("route_ready").toBool() ||
            snapshot.value("route_id") != route.value("route_id"))
            return {};
        return route;
    }

private:
    static void syncSystemClock(double stampMs)
    {
        static const QString helper = QStringLiteral("/usr/local/sbin/visteon-set-clock");
        if (!QFile::exists(helper))
            return;
        const qint64 epochSec = qint64(stampMs / 1000.0);
        QProcess::startDetached(QStringLiteral("/usr/bin/sudo"),
            {QStringLiteral("-n"), helper, QString::number(epochSec)});
    }

    static QJsonObject select(const QJsonObject &data, const QStringList &keys)
    {
        QJsonObject out;
        for (const auto &key : keys)
            if (data.contains(key)) out.insert(key, data.value(key));
        return out;
    }
    QJsonObject position, navigation, route;
    QElapsedTimer positionAge, navigationAge, sessionClock;
    double positionSequence = -1, navigationSequence = -1;
    double sessionStampMs = 0;
    bool clockSynced = false;
};
