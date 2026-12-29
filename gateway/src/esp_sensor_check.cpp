#include <QCoreApplication>
#include <QDebug>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTimer>
#include <QUrl>
#include <QWebSocket>

static bool inRange(const QJsonValue &value, double maximum)
{
    return value.isDouble() && value.toDouble() >= 0 && value.toDouble() <= maximum;
}

int main(int argc, char **argv)
{
    QCoreApplication app(argc, argv);
    QWebSocket socket;
    QTimer retry;
    retry.setInterval(1500);
    auto connectLocal = [&] {
        if (socket.state() == QAbstractSocket::UnconnectedState)
            socket.open(QUrl(QStringLiteral("ws://127.0.0.1:8765")));
    };
    bool received = false;
    QObject::connect(&socket, &QWebSocket::textMessageReceived, &app, [&](const QString &message) {
        const auto frame = QJsonDocument::fromJson(message.toUtf8()).object();
        if (!frame.contains("sensor_valid")) return;
        received = true;
        if (frame.value("sensor_source").toString() != "ble" ||
            !frame.value("sensor_valid").toBool() || !inRange(frame.value("fuel"), 100) ||
            !inRange(frame.value("battery_percent"), 100) || !inRange(frame.value("battery"), 19)) return;
        qInfo().noquote() << "ESP32_LIVE  fuel" << frame.value("fuel").toDouble() << "%  battery"
                          << frame.value("battery_percent").toDouble() << "%  voltage"
                          << frame.value("battery").toDouble() << "V";
        app.quit();
    });
    QObject::connect(&retry, &QTimer::timeout, &app, connectLocal);
    retry.start();
    connectLocal();
    QTimer::singleShot(90000, &app, [&] {
        qWarning() << (received ? "Dashboard data received. No complete BLE sensor sample in 90 seconds."
                                : "No dashboard data received from the backend in 90 seconds.");
        app.exit(2);
    });
    return app.exec();
}
