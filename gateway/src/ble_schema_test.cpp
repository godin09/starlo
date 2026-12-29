#include <QCoreApplication>
#include <QDebug>
#include "ble_json_schema.h"

int main(int argc, char *argv[])
{
    QCoreApplication app(argc, argv);

    int failures = 0;

    auto check = [&](const QString &name,
                     quint8 type,
                     const QJsonObject &data,
                     bool expected) {

        QString error;

        bool result =
            BleJsonSchema::validate(type, data, error);

        if (result == expected) {
            qInfo() << "[PASS]" << name;
        } else {
            qCritical() << "[FAIL]" << name << error;
            ++failures;
        }
    };

    // Test fixtures only; never sent to the dashboard.
    QJsonObject position{
        {"version", 1},
        {"type", "position"},
        {"sequence", 1},
        {"latitude", 11.0},
        {"longitude", 77.0},
        {"heading", 90.0},
        {"speed_kmh", 25.0},
        {"accuracy_m", 5.0},
        {"timestamp_ms", 1800000000000.0}
    };

    check("Valid GPS position", 1, position, true);

    auto invalid = position;
    invalid["latitude"] = 120.0;

    check("Invalid latitude", 1, invalid, false);

    invalid = position;
    invalid.remove("longitude");

    check("Missing longitude", 1, invalid, false);

    invalid = position;
    invalid["version"] = 99;

    check("Wrong protocol version", 1, invalid, false);

    invalid = position;
    invalid["speed_kmh"] = -10;

    check("Negative speed", 1, invalid, false);

    invalid = position;
    invalid["heading"] = QJsonValue(QJsonValue::Null);

    check("Unavailable heading", 1, invalid, true);

    QJsonObject navigation{
        {"version", 1},
        {"type", "navigation"},
        {"sequence", 2},
        {"active", true},
        {"route_id", "test_route"},
        {"maneuver", "turn_right"},
        {"street", "Test Street"},
        {"distance_m", 250},
        {"remaining_m", 5000},
        {"remaining_time_s", 600},
        {"timestamp_ms", 1800000000000.0}
    };

    check("Valid navigation", 2, navigation, true);

    invalid = navigation;
    invalid["distance_m"] = -20;

    check("Negative distance", 2, invalid, false);

    invalid = navigation;
    invalid.remove("route_id");

    check("Missing route ID", 2, invalid, false);

    QJsonObject inactive{
        {"version", 1},
        {"type", "navigation"},
        {"sequence", 3},
        {"active", false},
        {"timestamp_ms", 1800000000000.0}
    };

    check("Navigation inactive", 2, inactive, true);

    QJsonObject route{
        {"version", 1},
        {"type", "route"},
        {"route_id", "test_route"},
        {"encoding", "polyline6"},
        {"geometry", "??_ibE_ibE"}
    };

    check("Valid route geometry", 3, route, true);

    invalid = route;
    invalid["geometry"] = "";
    check("Empty route geometry", 3, invalid, false);

    invalid = route;
    invalid["geometry"] = "??_";
    check("Truncated route geometry", 3, invalid, false);

    invalid = route;
    invalid["geometry"] = "??!A";
    check("Invalid geometry character", 3, invalid, false);

    invalid = route;
    invalid["encoding"] = "polyline5";
    check("Wrong route encoding", 3, invalid, false);

    invalid = route;
    invalid.remove("route_id");
    check("Missing route identifier", 3, invalid, false);

    QList<RoutePoint> decoded;
    if (Polyline6::decode("??_ibE_ibE", decoded) &&
        decoded.size() == 2 &&
        std::abs(decoded[1].latitude - 0.1) < 1e-9 &&
        std::abs(decoded[1].longitude - 0.1) < 1e-9) {
        qInfo() << "[PASS] Polyline6 coordinate accuracy";
    } else {
        qCritical() << "[FAIL] Polyline6 coordinate accuracy";
        ++failures;
    }

    qInfo() << "[TEST] Total failures:" << failures;

    return failures == 0 ? 0 : 1;
}
