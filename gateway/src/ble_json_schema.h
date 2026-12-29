#pragma once

#include <QJsonObject>
#include <QJsonValue>
#include <QString>
#include <cmath>
#include "polyline6_decoder.h"

namespace BleJsonSchema {

inline bool numberInRange(
    const QJsonValue &value,
    double minimum,
    double maximum)
{
    if (!value.isDouble())
        return false;

    const double n = value.toDouble();

    return std::isfinite(n) &&
           n >= minimum &&
           n <= maximum;
}

inline bool unsignedInteger(
    const QJsonValue &value,
    double maximum)
{
    return numberInRange(value, 0, maximum) &&
           std::floor(value.toDouble()) ==
               value.toDouble();
}

inline bool optionalNumber(
    const QJsonObject &object,
    const QString &key,
    double minimum,
    double maximum)
{
    const auto value = object.value(key);

    return value.isUndefined() ||
           value.isNull() ||
           numberInRange(value, minimum, maximum);
}

inline bool validate(
    quint8 type,
    const QJsonObject &data,
    QString &error)
{
    error.clear();

    if (type == 3) {
        if (data.value("version").toDouble() != 1.0 ||
            data.value("type").toString() != "route" ||
            data.value("encoding").toString() != "polyline6") {
            error = "Invalid route format";
            return false;
        }

        const QString routeId = data.value("route_id").toString();

        if (routeId.isEmpty() || routeId.size() > 128) {
            error = "Invalid route ID";
            return false;
        }

        QList<RoutePoint> points;

        if (!Polyline6::decode(
                data.value("geometry").toString(), points)) {
            error = "Invalid route geometry";
            return false;
        }

        return true;
    }

    if (!data.value("version").isDouble() ||
        data.value("version").toDouble() != 1.0) {
        error = "Unsupported protocol version";
        return false;
    }

    if (!unsignedInteger(
            data.value("sequence"),
            9007199254740991.0)) {
        error = "Invalid sequence number";
        return false;
    }

    if (!unsignedInteger(
            data.value("timestamp_ms"),
            9007199254740991.0) ||
        data.value("timestamp_ms").toDouble() == 0) {
        error = "Invalid timestamp";
        return false;
    }

    if (type == 1) {

        if (data.value("type").toString() !=
            "position") {
            error = "Incorrect position message type";
            return false;
        }

        if (!numberInRange(
                data.value("latitude"), -90, 90) ||
            !numberInRange(
                data.value("longitude"), -180, 180)) {
            error = "Invalid GPS coordinates";
            return false;
        }

        if (!optionalNumber(
                data, "heading", 0, 360) ||
            !optionalNumber(
                data, "speed_kmh", 0, 1000) ||
            !optionalNumber(
                data, "accuracy_m", 0, 100000)) {
            error = "Invalid GPS measurement";
            return false;
        }

        return true;
    }

    if (type == 2) {

        if (data.value("type").toString() !=
            "navigation" ||
            !data.value("active").isBool()) {
            error = "Invalid navigation message";
            return false;
        }

        // Inactive navigation needs no route details.
        if (!data.value("active").toBool())
            return true;

        if (!data.value("route_id").isString() ||
            data.value("route_id").toString().isEmpty()) {
            error = "Missing route ID";
            return false;
        }

        if (!data.value("maneuver").isString() ||
            data.value("maneuver").toString().isEmpty() ||
            !data.value("street").isString()) {
            error = "Invalid maneuver or street";
            return false;
        }

        if (!numberInRange(
                data.value("distance_m"), 0, 1e8) ||
            !numberInRange(
                data.value("remaining_m"), 0, 1e8) ||
            !numberInRange(
                data.value("remaining_time_s"), 0, 1e8)) {
            error = "Invalid navigation distance or ETA";
            return false;
        }

        return true;
    }

    error = "Unsupported message type";
    return false;
}

}
