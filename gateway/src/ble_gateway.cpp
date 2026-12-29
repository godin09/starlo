#include <QJsonDocument>
#include <QJsonArray>
#include "ble_gateway.h"
#include <QCoreApplication>
#include <QRegularExpression>
#include <QtDBus/QtDBus>
#include <QMap>
#include <QDebug>
#include "ble_packet_codec.h"
#include "ble_packet_encoder.h"
#include <QTimer>
#include <QBuffer>
#include <QFile>
#include <QImageReader>
#include <QSaveFile>
#include <QUrl>
#include <QUuid>

using InterfaceMap = QMap<QString, QVariantMap>;
using ManagedObjects = QMap<QDBusObjectPath, InterfaceMap>;

Q_DECLARE_METATYPE(InterfaceMap)
Q_DECLARE_METATYPE(ManagedObjects)

// Resolve the addressed remote player, or an unambiguous single player.
// Only the currently approved, connected music phone is eligible.
static void updateMedia(BleGatewayState &state, const ManagedObjects &objects)
{
    const auto device = state.bluetooth.approvedAudioPath(false);
    const auto previousDevice = state.mediaDevice;
    const auto previousTarget = state.mediaTarget;
    state.mediaDevice.clear();
    state.mediaTarget.clear();
    state.mediaInterface.clear();
    state.mediaTrack = QJsonObject{};
    if (!device.isEmpty()) {
        const auto interfaces = objects.value(QDBusObjectPath(device));
        const auto props = interfaces.value("org.bluez.Device1");
        const auto control = interfaces.value("org.bluez.MediaControl1");
        if (props.value("Connected").toBool()) {
            QStringList players;
            for (auto it = objects.cbegin(); it != objects.cend(); ++it) {
                const auto path = it.key().path();
                if (!path.startsWith(device + "/")) continue;
                const auto p = it.value().value("org.bluez.MediaPlayer1");
                if (!p.isEmpty() && p.value("Device").value<QDBusObjectPath>().path() == device)
                    players.append(path);
            }
            const auto addressed = control.value("Player").value<QDBusObjectPath>().path();
            QString chosen;
            if (players.contains(addressed)) chosen = addressed;
            else if (players.size() == 1 && (addressed.isEmpty() || addressed == "/")) chosen = players.first();
            if (!chosen.isEmpty()) {
                const auto player = objects.value(QDBusObjectPath(chosen)).value("org.bluez.MediaPlayer1");
                const auto raw = player.value("Track");
                const QVariantMap track = raw.metaType() == QMetaType::fromType<QDBusArgument>()
                    ? qdbus_cast<QVariantMap>(raw.value<QDBusArgument>()) : raw.toMap();
                state.mediaDevice = device;
                state.mediaTarget = chosen;
                state.mediaInterface = "org.bluez.MediaPlayer1";
                state.mediaTrack = {{"title", track.value("Title").toString().left(512)},
                                    {"artist", track.value("Artist").toString().left(512)},
                                    {"album", track.value("Album").toString().left(512)},
                                    {"playback", player.value("Status").toString().left(32)}};
                // AVRCP times are uint32 milliseconds. Never convert an absent
                // value to zero or display the maximum-uint32 end/unknown marker.
                bool durationOk = false, positionOk = false;
                const auto duration = track.value("Duration").toUInt(&durationOk);
                const auto position = player.value("Position").toUInt(&positionOk);
                durationOk = durationOk && duration > 0 && duration != 0xffffffffu;
                positionOk = positionOk && position != 0xffffffffu;
                if (durationOk)
                    state.mediaTrack["duration_ms"] = double(duration);
                if (positionOk)
                    state.mediaTrack["position_ms"] = double(durationOk ? qMin(position, duration) : position);
            } else if (control.value("Connected").toBool() && players.isEmpty() &&
                       (addressed.isEmpty() || addressed == "/")) {
                // Older AVRCP implementations may expose transport controls only.
                state.mediaDevice = device;
                state.mediaTarget = device;
                state.mediaInterface = "org.bluez.MediaControl1";
            }
        }
    }
    if (!state.artworkFile.isEmpty()) {
        const auto title = state.mediaTrack.value("title").toString().trimmed();
        const int duration = state.mediaTrack.value("duration_ms").toInt();
        if (state.artworkPeer == state.mediaDevice && state.artworkTitle == title &&
                duration > 0 && qAbs(qint64(duration) - state.artworkDuration) <= 1000) {
            state.mediaTrack["artwork_url"] = QUrl::fromLocalFile(state.artworkFile).toString();
        } else {
            QFile::remove(state.artworkFile);
            state.artworkFile.clear();
        }
    }
    if (previousDevice != state.mediaDevice || previousTarget != state.mediaTarget)
        state.mediaCommandStatus.clear();
}

static const QString ROOT = "/com/visteon/gatt";
static const QString SERVICE = ROOT + "/service0";
static const QString ADV = "/com/visteon/advertisement0";
static const QString SUFFIX =
    "-9b3d-4fa2-8c1e-6d5b02a10001";

class ObjectManager : public QObject
{
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface",
                "org.freedesktop.DBus.ObjectManager")

public:
    ManagedObjects objects;

public slots:
    ManagedObjects GetManagedObjects()
    {
        return objects;
    }
};

class GattService : public QObject
{
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface",
                "org.bluez.GattService1")

    Q_PROPERTY(QString UUID READ uuid)
    Q_PROPERTY(bool Primary READ primary)

public:
    QString uuid() const
    {
        return "7f510000" + SUFFIX;
    }

    bool primary() const
    {
        return true;
    }

    QVariantMap properties() const
    {
        return {
            {"UUID", uuid()},
            {"Primary", primary()}
        };
    }
};

class GattCharacteristic : public QObject, protected QDBusContext
{
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface",
                "org.bluez.GattCharacteristic1")

    Q_PROPERTY(QString UUID READ uuid)
    Q_PROPERTY(QDBusObjectPath Service READ service)
    Q_PROPERTY(QStringList Flags READ flags)
    Q_PROPERTY(bool Notifying READ notifying)

public:
    GattCharacteristic(
        const QString &id,
        const QStringList &flags,
        BleGatewayState &state,
        QObject *parent = nullptr)
        : QObject(parent),
          m_state(state),
          m_uuid(id + SUFFIX),
          m_flags(flags)
    {
    }

    QString uuid() const
    {
        return m_uuid;
    }

    QStringList flags() const
    {
        return m_flags;
    }

    QDBusObjectPath service() const
    {
        return QDBusObjectPath(SERVICE);
    }

    bool notifying() const
    {
        return m_notifying;
    }

    QVariantMap properties() const
    {
        return {
            {"UUID", uuid()},
            {"Service", QVariant::fromValue(service())},
            {"Flags", flags()},
            {"Notifying", notifying()}
        };
    }

public slots:
    QByteArray ReadValue(const QVariantMap &options)
    {
        if (m_uuid.startsWith("7f510004")) {
            if (!fromBluez()) return {};
            const QString path=qdbus_cast<QDBusObjectPath>(options.value("device")).path();
            if (!m_state.connected || m_state.peerPath!=m_state.bluetooth.peer())
                return QByteArray(1,char(0xd3))+"SELECT";
            if (path!=m_state.peerPath) return QByteArray(1,char(0xd3))+"SELECT";
        }
        if (!authorize(options))
            return {};
        if (options.value("offset").toUInt() != 0) {
            sendErrorReply("org.bluez.Error.InvalidOffset", "Offset not supported");
            return {};
        }

        if (m_uuid.startsWith("7f510004")) {
            if (m_state.sync.client) m_state.sync.seen.start();
            const auto frame=m_state.sync.frame();
            CockpitSync::trace("TX",frame);
            return frame;
        }
        if (m_uuid.startsWith("7f510007")) {
            return m_state.pollPhone();
        }
        qInfo() << "[GATT] Authorized read:"
 << m_uuid;

        if (m_state.transportProbe)
            return QByteArray("PROBE");
        sendErrorReply("org.bluez.Error.NotSupported", "Unknown characteristic");
        return {};
    }

    void WriteValue(
        const QByteArray &value,
        const QVariantMap &options)
    {
        const bool artwork = m_uuid.startsWith("7f510006");
        if (artwork) {
            if (!authorize(options)) return;
            const QString peer = qdbus_cast<QDBusObjectPath>(options.value("device")).path();
            if (peer.isEmpty() || peer != m_state.bluetooth.approvedAudioPath(false) ||
                    peer != m_state.mediaDevice) {
                sendErrorReply("org.bluez.Error.NotAuthorized", "Approved music phone required");
                return;
            }
        } else if (!authorize(options)) {
            return;
        }

        if (m_state.transportProbe)
            qInfo() << "[GATT] Authorized write:" << m_uuid
                    << "Bytes:" << value.size();

        if (m_epoch != m_state.epoch) {
            m_codec = BlePacketCodec{};
            m_epoch = m_state.epoch;
        }

        const auto device = qdbus_cast<QDBusObjectPath>(
            options.value("device"));

        if (options.value("offset").toUInt() != 0 ||
            options.value("prepare-authorize").toBool())
            return;

        if (m_uuid.startsWith("7f510007")) {
            m_state.phoneReply(value);
            return;
        }
        if (m_uuid.startsWith("7f510005")) {
            if (!m_state.sync.receive(value)) {
                sendErrorReply("org.bluez.Error.InvalidArguments","Invalid sync packet");
                return;
            }
            CockpitSync::trace("RX",value);
            return;
        }
        const quint8 type =

            quint8(m_uuid.mid(6, 2).toUInt(nullptr, 16));

        if (artwork) {
            m_codec.receive(device.path(), type, value, [this, &device](quint8, const QJsonObject &data) {
                const QString title = data.value("title").toString().trimmed();
                const int duration = data.value("duration_ms").toInt();
                const int currentDuration = m_state.mediaTrack.value("duration_ms").toInt();
                if (title.isEmpty() || title != m_state.mediaTrack.value("title").toString().trimmed() ||
                        duration <= 0 || currentDuration <= 0 || qAbs(qint64(currentDuration) - duration) > 1000 ||
                        !m_state.artworkDir.isValid()) return;
                const QByteArray jpeg = QByteArray::fromBase64(data.value("jpeg").toString().toLatin1(),
                                                                QByteArray::AbortOnBase64DecodingErrors);
                if (jpeg.isEmpty() || jpeg.size() > 45000) return;
                QBuffer buffer;
                buffer.setData(jpeg);
                buffer.open(QIODevice::ReadOnly);
                QImageReader reader(&buffer, "jpeg");
                const QSize size = reader.size();
                if (!size.isValid() || size.isEmpty() || size.width() > 256 || size.height() > 256) return;
                const QImage image = reader.read();
                if (image.isNull()) return;
                const QString path = m_state.artworkDir.filePath(QUuid::createUuid().toString() + ".jpg");
                QSaveFile file(path);
                if (!file.open(QIODevice::WriteOnly) || !image.save(&file, "JPEG") || !file.commit()) return;
                if (!m_state.artworkFile.isEmpty()) QFile::remove(m_state.artworkFile);
                m_state.artworkFile = path;
                m_state.artworkTitle = title;
                m_state.artworkDuration = duration;
                m_state.artworkPeer = device.path();
                m_state.mediaTrack["artwork_url"] = QUrl::fromLocalFile(path).toString();
            });
            return;
        }
        if (type == 1 || type == 2 || type == 3)
            m_codec.receive(device.path(), type, value,
                [this](quint8 kind, const QJsonObject &data) {
                    QString reason;
                    if (m_state.navigation.accept(kind, data))
                        qInfo() << "[BLE] Accepted navigation message type:" << kind;
                    else
                        qWarning() << "[BLE] Navigation message rejected" << kind << reason;
                });
        else
            sendErrorReply("org.bluez.Error.NotSupported","Unknown operation");

    }

    void StartNotify()
    {
        if (!fromBluez())
            return;
        m_notifying = true;
        qInfo() << "[GATT] Notify enabled:" << m_uuid;
    }

    void StopNotify()
    {
        if (!fromBluez())
            return;
        m_notifying = false;
        qInfo() << "[GATT] Notify disabled:" << m_uuid;
    }

private:
    bool fromBluez()
    {
        if (calledFromDBus() &&
            message().service() == m_state.bluezOwner)
            return true;
        if (calledFromDBus())
            sendErrorReply("org.bluez.Error.NotAuthorized",
                           "Unexpected D-Bus sender");
        return false;
    }

    bool authorize(const QVariantMap &options)
    {
        if (!fromBluez())
            return false;
        const auto peer = qdbus_cast<QDBusObjectPath>(
            options.value("device")).path();
        if (!m_state.connected || peer!=m_state.peerPath || !m_state.bluetooth.currentPhone(peer)) {
            sendErrorReply("org.bluez.Error.NotAuthorized",
                           "BlueZ GATT peer required");
            qWarning() << "[GATT] Read/write denied (invalid peer):" << peer;
            return false;
        }
        return true;
    }

    BleGatewayState &m_state;
    BlePacketCodec m_codec;
    quint64 m_epoch = 0;
    QString m_uuid;
    QStringList m_flags;
    bool m_notifying = false;
};

class Advertisement : public QObject
{
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface",
                "org.bluez.LEAdvertisement1")

    Q_PROPERTY(QString Type READ type)
    Q_PROPERTY(QString LocalName READ localName)
    Q_PROPERTY(QStringList ServiceUUIDs READ serviceUuids)

public:
    QString type() const
    {
        return "peripheral";
    }

    QStringList serviceUuids() const {
        return {"7f510000" + SUFFIX};
    }

    QString localName() const
    {
        return "Visteon-Cluster";
    }

public slots:
    void Release()
    {
        qInfo() << "[BLE] Advertisement released";
    }
};

void startBleGateway(QCoreApplication &app, BleGatewayState &state)
{
    state.transportProbe = qEnvironmentVariableIntValue("VISTEON_BLE_PROBE") == 1;
    qInfo() << "[BLE] Navigation authorization uses saved touchscreen selection";

    qDBusRegisterMetaType<InterfaceMap>();
    qDBusRegisterMetaType<ManagedObjects>();

    auto bus = QDBusConnection::systemBus();

    if (!bus.isConnected()) {
        qCritical() << "[BLE] System bus unavailable";
        return;
    }

    const auto owner = bus.interface()->serviceOwner("org.bluez");
    if (!owner.isValid() || owner.value().isEmpty()) {
        qWarning() << "[BLE] BlueZ unavailable; backend remains active";
        return;
    }
    state.bluezOwner = owner.value();

    auto *manager = new ObjectManager;
    auto *service = new GattService;
    auto *advertisement = new Advertisement;
    manager->setParent(&app);
    service->setParent(&app);
    advertisement->setParent(&app);

    auto *poll = new QTimer(&app);
    auto refresh = [bus, &app, &state]() {
        auto request = QDBusMessage::createMethodCall(
            state.bluezOwner, "/", "org.freedesktop.DBus.ObjectManager", "GetManagedObjects");
        auto *watch = new QDBusPendingCallWatcher(bus.asyncCall(request, 750), &app);
        QObject::connect(watch, &QDBusPendingCallWatcher::finished,
            &app, [&state](QDBusPendingCallWatcher *call) {
                QDBusPendingReply<ManagedObjects> reply = *call;
                call->deleteLater();
                QList<BluetoothDevice> devices;
                if (!reply.isError()) {
                    const auto objects = reply.value();
                    for (auto it = objects.cbegin(); it != objects.cend(); ++it) {
                        const QString path = it.key().path();
                        if (!path.startsWith("/org/bluez/hci0/dev_")) continue;
                        const auto props = it.value().value("org.bluez.Device1");
                        if (props.isEmpty()) continue;
                        BluetoothDevice d;
                        d.path = path;
                        d.address = props.value("Address").toString().toUpper();
                        d.name = props.value("Alias", d.address).toString();
                        d.icon = props.value("Icon").toString();
                        d.uuids = props.value("UUIDs").toStringList();
                        d.paired = props.value("Paired").toBool();
                        d.bonded = props.value("Bonded").toBool();
                        d.connected = props.value("Connected").toBool();
                        d.blocked = props.value("Blocked").toBool();
                        d.discovered = props.contains("RSSI");
                        devices.append(d);
                    }
                }

                auto &radio = state.bluetooth.radio;
                const auto before = radio.status();
                QVariantMap adapter;
                if (!reply.isError())
                    adapter = reply.value().value(QDBusObjectPath("/org/bluez/hci0")).value("org.bluez.Adapter1");
                radio.observe(!reply.isError(), adapter);
                if (before != radio.status())
                    qInfo() << "[Radio]" << (radio.ready() ? QStringLiteral("Ready") : radio.status());
                state.bluetooth.update(devices, !reply.isError());

                if (state.speakerTrace.active()) {
                    QVariantMap properties;
                    if (!reply.isError())
                        properties = reply.value().value(QDBusObjectPath(state.speakerTrace.path()))
                                         .value("org.bluez.Device1");
                    state.speakerTrace.observe(properties, reply.error().name());
                }
                updateMedia(state, reply.isError() ? ManagedObjects{} : reply.value());
                const QString peer = state.bluetooth.peer();
                if (peer != state.peerPath) {
                    state.setPeer(peer);
                    qInfo() << "[BLE] Authorized bonded phone link:" << state.connected;
                }
            });
    };
    QObject::connect(poll, &QTimer::timeout, &app, refresh);
    poll->start(500);
    refresh();

    auto exportFlags =
        QDBusConnection::ExportAllSlots |
        QDBusConnection::ExportAllProperties;

    if (!bus.registerObject(
            ROOT, manager, exportFlags) ||
        !bus.registerObject(
            SERVICE, service, exportFlags) ||
        !bus.registerObject(
            ADV, advertisement, exportFlags)) {

        qCritical() << "[BLE] Object export failed";
        return;
    }

    manager->objects.insert(
        QDBusObjectPath(SERVICE),
        InterfaceMap{
            {"org.bluez.GattService1",
             service->properties()}
        });

    QStringList ids = {
        "7f510001",
        "7f510002",
        "7f510003",
        "7f510004",
        "7f510005",
        "7f510006"
    };

    QList<QStringList> flags = {
        {"write", "write-without-response"},
        {"write", "write-without-response"},
        {"write"},
        {"read", "notify", "encrypt-read"},
        {"write", "encrypt-write"},
        {"write"}
    };

    ids.append("7f510007");
    flags.append(QStringList{"read","write"});
    for (int i = 0; i < ids.size(); ++i) {

        auto *characteristic =
            new GattCharacteristic(
                ids[i], flags[i], state, &app);

        QString path =
            SERVICE + "/char" + QString::number(i);

        if (!bus.registerObject(
                path,
                characteristic,
                exportFlags)) {

            qCritical() << "[GATT] Export failed:" << path;
            return;
        }

        manager->objects.insert(
            QDBusObjectPath(path),
            InterfaceMap{
                {"org.bluez.GattCharacteristic1",
                 characteristic->properties()}
            });

        qInfo() << "[GATT] Exported:"
                << characteristic->uuid();

        if (i == 3) {
            auto *timer = new QTimer(characteristic);

            QObject::connect(timer, &QTimer::timeout,
                characteristic,
                [bus,path,characteristic,&state,last=QByteArray{},age=QElapsedTimer{}]() mutable {
                    if (!state.connected || !characteristic->notifying()) {age.invalidate();return;}
                    // StartNotify has no per-device identity. Never broadcast sensor bytes.
                    const auto key=state.sync.frame().left(18);
                    if (age.isValid() && age.elapsed()<950 && key==last) return;
                    const auto payload=QByteArray(1,char(0xd0));
                    QVariantMap changed;
                    changed.insert("Value", payload);

                    auto signal = QDBusMessage::createSignal(
                        path,
                        "org.freedesktop.DBus.Properties",
                        "PropertiesChanged");

                    signal << QString("org.bluez.GattCharacteristic1")
                           << changed
                           << QStringList{};

                    if (bus.send(signal)) {last=key;age.start();CockpitSync::trace("WAKE",payload);}
                });

            timer->start(65);
        }
    }

    auto request = QDBusMessage::createMethodCall(
        state.bluezOwner,
        "/org/bluez/hci0",
        "org.bluez.GattManager1",
        "RegisterApplication"
    );

    request << QVariant::fromValue(QDBusObjectPath(ROOT))
            << QVariantMap{};

    auto *watcher = new QDBusPendingCallWatcher(
        bus.asyncCall(request, 10000), &app);

    QObject::connect(
        watcher,
        &QDBusPendingCallWatcher::finished,
        &app,
        [bus, &app, &state](QDBusPendingCallWatcher *call) {

            QDBusPendingReply<> reply = *call;
            call->deleteLater();

            if (reply.isError()) {
                qCritical() << "[GATT] Registration failed:"
                            << reply.error().message();
                return;
            }

            state.registered = true;
            qInfo() << "[GATT] Application registered";

            if (qEnvironmentVariableIntValue("VISTEON_DISABLE_BLE_ADV") == 1) {
                state.advertising = false;
                qInfo() << "[BLE] Advertising disabled for diagnostic test";
                return;
            }

            auto advRequest =
                QDBusMessage::createMethodCall(
                    state.bluezOwner,
                    "/org/bluez/hci0",
                    "org.bluez.LEAdvertisingManager1",
                    "RegisterAdvertisement");

            advRequest
                << QVariant::fromValue(QDBusObjectPath(ADV))
                << QVariantMap{};

            auto *advWatcher = new QDBusPendingCallWatcher(
                bus.asyncCall(advRequest, 10000), &app);

            QObject::connect(
                advWatcher,
                &QDBusPendingCallWatcher::finished,
                &app,
                [&state](QDBusPendingCallWatcher *call) {

                    QDBusPendingReply<> reply = *call;
                    call->deleteLater();

                    if (reply.isError()) {
                        qCritical()
                            << "[BLE] Advertising failed:"
                            << reply.error().message();
                        return;
                    }

                    state.advertising = true;
                    qInfo()
                        << "[BLE] Visteon-Cluster advertising";

                    qInfo()
                        << "[BLE] Six GATT characteristics ready";
                });
        });

}

#include "ble_gateway.moc"
