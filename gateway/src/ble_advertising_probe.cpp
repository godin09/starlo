#include <QCoreApplication>
#include <QObject>
#include <QDBusAbstractAdaptor>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusObjectPath>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QVariantMap>
#include <QDebug>

class Advertisement : public QDBusAbstractAdaptor
{
    Q_OBJECT

    Q_CLASSINFO("D-Bus Interface",
                "org.bluez.LEAdvertisement1")

    Q_PROPERTY(QString Type READ type)
    Q_PROPERTY(QString LocalName READ localName)

public:
    explicit Advertisement(QObject *parent)
        : QDBusAbstractAdaptor(parent)
    {
    }

    QString type() const
    {
        return QStringLiteral("peripheral");
    }

    QString localName() const
    {
        return QStringLiteral("Visteon-Cluster");
    }

public slots:
    void Release()
    {
        qInfo() << "[BLE] Advertisement released";
    }
};

int main(int argc, char *argv[])
{
    QCoreApplication app(argc, argv);

    auto bus = QDBusConnection::systemBus();

    if (!bus.isConnected()) {
        qCritical() << "[BLE] System D-Bus unavailable";
        return 1;
    }

    QObject advertisement;
    new Advertisement(&advertisement);

    const QString path =
        QStringLiteral("/com/visteon/advertisement0");

    if (!bus.registerObject(
            path,
            &advertisement,
            QDBusConnection::ExportAdaptors)) {

        qCritical() << "[BLE] Cannot export advertisement";
        return 1;
    }

    auto request = QDBusMessage::createMethodCall(
        "org.bluez",
        "/org/bluez/hci0",
        "org.bluez.LEAdvertisingManager1",
        "RegisterAdvertisement"
    );

    request << QVariant::fromValue(QDBusObjectPath(path))
            << QVariantMap{};

    auto *watcher = new QDBusPendingCallWatcher(
        bus.asyncCall(request, 5000), &app
    );

    QObject::connect(
        watcher,
        &QDBusPendingCallWatcher::finished,
        &app,
        [&](QDBusPendingCallWatcher *call) {

            QDBusPendingReply<> reply = *call;

            if (reply.isError()) {
                qWarning() << "[BLE] Registration failed:"
                           << reply.error().name()
                           << reply.error().message();

                app.exit(1);
            } else {
                qInfo() << "[BLE] Advertisement registered";
                qInfo() << "[BLE] Device: Visteon-Cluster";
                qInfo() << "[BLE] Ready for discovery";
            }

            call->deleteLater();
        });

    return app.exec();
}

#include "ble_advertising_probe.moc"
