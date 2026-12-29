#include <QCoreApplication>
#include <QDebug>
#include <QJsonDocument>
#include "ble_navigation_state.h"
#include "ble_packet_codec.h"
#include "ble_packet_encoder.h"

int main(int argc, char **argv)
{
    QCoreApplication app(argc, argv);
    BleNavigationState state;
    int failures = 0;
    auto check = [&](bool ok, const char *name) {
        if (ok) qInfo() << "[PASS]" << name;
        else { qCritical() << "[FAIL]" << name; ++failures; }
    };
    const double now = double(QDateTime::currentMSecsSinceEpoch());
    QJsonObject pos{{"version", 1}, {"type", "position"}, {"sequence", 1},
        {"timestamp_ms", now}, {"latitude", 0.0}, {"longitude", 0.0}};
    BlePacketCodec codec;
    const auto packets = encodeBleMessage(1, 1, QJsonDocument(pos).toJson(QJsonDocument::Compact));
    bool accepted = false;
    for (qsizetype i = packets.size(); i > 0; --i)
        codec.receive("fixture", 1, packets.at(i - 1),
            [&](quint8 type, const QJsonObject &data) { accepted = state.accept(type, data); });
    check(accepted && state.snapshot(true).value("position_valid").toBool(), "Fragmented position accepted");
    check(!state.accept(1, pos), "Duplicate sequence rejected");
    pos["sequence"] = 2; pos["timestamp_ms"] = now - 60000;
    check(!state.accept(1, pos), "Stale timestamp rejected");
    check(!state.accept(1, QJsonObject{{"test", true}}), "Test data not accepted as navigation");
    QJsonObject route{{"version", 1}, {"type", "route"}, {"route_id", "fixture"},
        {"encoding", "polyline6"}, {"geometry", "??AA"}};
    check(state.accept(3, route), "Route accepted");
    QJsonObject nav{{"version", 1}, {"type", "navigation"}, {"sequence", 1},
        {"timestamp_ms", now}, {"active", true}, {"route_id", "fixture"},
        {"maneuver", "turn_right"}, {"street", "Test"}, {"distance_m", 10},
        {"remaining_m", 20}, {"remaining_time_s", 30}};
    check(state.accept(2, nav) && state.snapshot(true).value("route_ready").toBool(), "Matching route ready");
    const auto firstRoute = state.routeForSnapshot(state.snapshot(true));
    check(firstRoute.value("route_id").toString() == "fixture" &&
          firstRoute.value("points").toArray().size() == 2, "Route coordinates delivered");
    check(state.routeForSnapshot(state.snapshot(false)).isEmpty(), "Disconnected route hidden");
    route["geometry"] = "??CC";
    check(state.accept(3, route) && state.routeForSnapshot(state.snapshot(true)) != firstRoute,
          "Same-ID geometry replacement delivered");
    route["route_id"] = "fixture-new";
    check(state.accept(3, route) && state.routeForSnapshot(state.snapshot(true)).isEmpty(),
          "Mismatched route hidden");
    nav["sequence"] = 2; nav["route_id"] = "fixture-new";
    check(state.accept(2, nav) && state.routeForSnapshot(state.snapshot(true)).value("route_id").toString() == "fixture-new",
          "Reroute becomes available");
    nav["sequence"] = 3; nav["active"] = false;
    check(state.accept(2, nav) && state.routeForSnapshot(state.snapshot(true)).isEmpty(),
          "Cancellation clears geometry");
    check(!state.snapshot(false).value("position_valid").toBool() &&
          !state.snapshot(false).contains("navigation"), "Disconnected snapshot hides data");
    state.clear();
    check(!state.snapshot(true).value("route_ready").toBool() &&
          !state.snapshot(true).value("position_valid").toBool(), "Session reset clears data");
    qInfo() << "[TEST] Total failures:" << failures;
    return failures ? 1 : 0;
}
