#pragma once

#include <QString>
#include <QList>
#include <QtGlobal>

struct RoutePoint
{
    double latitude;
    double longitude;
};

namespace Polyline6 {

inline bool readDelta(
    const QString &encoded,
    qsizetype &index,
    qint64 &delta)
{
    quint64 result = 0;

    for (int shift = 0; shift <= 25; shift += 5) {

        if (index >= encoded.size())
            return false;

        int c = encoded.at(index++).unicode() - 63;

        if (c < 0 || c > 63)
            return false;

        result |= quint64(c & 31) << shift;

        if (!(c & 32)) {
            delta = (result & 1)
                ? -qint64((result >> 1) + 1)
                : qint64(result >> 1);

            return true;
        }
    }

    return false;
}

inline bool decode(
    const QString &encoded,
    QList<RoutePoint> &points)
{
    points.clear();

    if (encoded.isEmpty() || encoded.size() > 65536)
        return false;

    qsizetype index = 0;
    qint64 lat = 0;
    qint64 lon = 0;

    QList<RoutePoint> decoded;

    while (index < encoded.size()) {

        qint64 dLat = 0;
        qint64 dLon = 0;

        if (!readDelta(encoded, index, dLat) ||
            !readDelta(encoded, index, dLon))
            return false;

        lat += dLat;
        lon += dLon;

        if (lat < -90000000 || lat > 90000000 ||
            lon < -180000000 || lon > 180000000)
            return false;

        decoded.append({
            lat / 1000000.0,
            lon / 1000000.0
        });

        if (decoded.size() > 32768)
            return false;
    }

    if (decoded.size() < 2)
        return false;

    points = decoded;
    return true;
}

}
