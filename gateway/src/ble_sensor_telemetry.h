#pragma once

#include <QObject>
#include <atomic>
#include <QDBusConnection>
#include <QThread>
#include <QMutex>
#include <QJsonObject>
#include <QDBusMessage>
#include <QDBusArgument>
#include <QDBusObjectPath>
#include <QDBusVariant>
#include <QDBusPendingCall>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QElapsedTimer>
#include <QTimer>
#include <QDateTime>
#include <QVariantMap>
#include <QMap>
#include <QByteArray>
#include <QDebug>
#include <cmath>

// Native BlueZ GATT client for the ESP32 sensor node ("VisteonSensor").
// The existing BleGateway remains the phone-facing GATT server; this class is
// the separate ESP32-facing GATT client.
//
// Two ESP32 firmware layouts are accepted (service 8f6d0001-...):
//   A) Arduino sketch: three text characteristics, each a plain number
//        8f6d0002  fuel percent      e.g. "65.0"
//        8f6d0003  battery percent   e.g. "50.0"   (optional)
//        8f6d0004  battery voltage   e.g. "12.6"
//   B) PlatformIO firmware: one characteristic 8f6d0005 carrying the old
//      serial CSV frame "ADC1,fuel,battery_voltage,speed,raw_fuel".
// Changed values arrive through notifications. A read every second refreshes
// unchanged values and the firmware watchdog without continuous ATT polling.
// A bench reading expires after 12 seconds without a successful update.
class BleSensorReader final : public QObject
{
    Q_OBJECT
public:
    explicit BleSensorReader(const std::atomic_bool &flag) : QObject(nullptr), defer(flag)
    {
        m_scanTimer.setInterval(2000);
        connect(&m_scanTimer, &QTimer::timeout, this, [this] { tick(); });
        m_readTimer.setInterval(1000);
        connect(&m_readTimer, &QTimer::timeout, this, [this] { readAll(); });
        tick();
        m_scanTimer.start();
    }

    ~BleSensorReader() override {
        QDBusConnection::disconnectFromBus("visteon-ble-sensor");
    }
    bool hasFuel() const { return fresh(m_fuelAt); }
    bool hasTemperature() const { return fresh(m_tempAt); }
    double temperature() const { return m_temp; }
    bool valid() const { return fresh(m_fuelAt) && fresh(m_batteryAt); }
    double fuel() const { return m_fuel; }
    bool hasRawFuel() const { return fresh(m_rawFuelAt); }
    double rawFuel() const { return m_rawFuel; }
    double battery() const { return m_battery; }
    bool hasBatteryPercent() const { return fresh(m_batteryPercentAt); }
    double batteryPercent() const { return m_batteryPercent; }

private:
    static constexpr const char *kBus = "org.bluez";
    static constexpr const char *kAdapter = "/org/bluez/hci0";
    static constexpr const char *kDeviceName = "VisteonSensor";
    static constexpr const char *kServiceUuid = "8f6d0001-7d2b-4f6a-9c3e-1a2b3c4d5e6f";
    static constexpr const char *kFuelUuid = "8f6d0002-7d2b-4f6a-9c3e-1a2b3c4d5e6f";
    static constexpr const char *kBatteryPercentUuid = "8f6d0003-7d2b-4f6a-9c3e-1a2b3c4d5e6f";
    static constexpr const char *kBatteryVoltageUuid = "8f6d0004-7d2b-4f6a-9c3e-1a2b3c4d5e6f";
    static constexpr const char *kCsvUuid = "8f6d0005-7d2b-4f6a-9c3e-1a2b3c4d5e6f";
    static constexpr qint64 kFreshMs = 3000;

    enum class Kind { Fuel, BatteryPercent, BatteryVoltage, Csv };

    using InterfaceMap = QMap<QString, QVariantMap>;
    using ManagedObjects = QMap<QDBusObjectPath, InterfaceMap>;

    static bool fresh(const QElapsedTimer &t) { return t.isValid() && t.elapsed() < kFreshMs; }

    static QVariant unwrap(const QVariant &v)
    {
        if (v.metaType() == QMetaType::fromType<QDBusVariant>()) return v.value<QDBusVariant>().variant();
        return v;
    }
    static QByteArray toBytes(const QVariant &v)
    {
        const QVariant value = unwrap(v);
        if (value.metaType() == QMetaType::fromType<QDBusArgument>()) {
            QByteArray bytes;
            value.value<QDBusArgument>() >> bytes;
            return bytes;
        }
        return value.toByteArray();
    }

    bool managedObjects(ManagedObjects &objects)
    {
        QDBusMessage msg = QDBusMessage::createMethodCall(
            QString::fromLatin1(kBus), QStringLiteral("/"),
            QStringLiteral("org.freedesktop.DBus.ObjectManager"), QStringLiteral("GetManagedObjects"));
        const QDBusMessage reply = m_bus.call(msg, QDBus::Block, 3000);
        if (reply.type() == QDBusMessage::ErrorMessage || reply.arguments().isEmpty()) return false;
        const QDBusArgument arg = reply.arguments().first().value<QDBusArgument>();
        objects.clear();
        arg.beginMap();
        while (!arg.atEnd()) {
            arg.beginMapEntry();
            QDBusObjectPath path;
            arg >> path;
            InterfaceMap interfaces;
            arg.beginMap();
            while (!arg.atEnd()) {
                arg.beginMapEntry();
                QString interfaceName;
                QVariantMap properties;
                arg >> interfaceName >> properties;
                arg.endMapEntry();
                interfaces.insert(interfaceName, properties);
            }
            arg.endMap();
            arg.endMapEntry();
            objects.insert(path, interfaces);
        }
        arg.endMap();
        return true;
    }

    bool deviceConnected(const ManagedObjects &objects) const
    {
        const auto dev = objects.value(QDBusObjectPath(m_devicePath)).value(QStringLiteral("org.bluez.Device1"));
        return !dev.isEmpty() && unwrap(dev.value(QStringLiteral("Connected"))).toBool();
    }

    QDBusMessage adapterCall(const QString &method)
    {
        return QDBusMessage::createMethodCall(QString::fromLatin1(kBus), QString::fromLatin1(kAdapter),
                                              QStringLiteral("org.bluez.Adapter1"), method);
    }

    // Our own LE discovery session. It uses a private D-Bus connection, so the
    // phone/speaker pairing code (which sets a BR/EDR-only filter and calls
    // StopDiscovery on the shared connection) cannot switch it off. Called on
    // every tick while not connected; "InProgress" just means it is running.
    void ensureDiscovery()
    {
        // Setting the filter restarts the scan, so only do it when starting.
        if (m_discoveryStarted) return;
        QDBusMessage filter = adapterCall(QStringLiteral("SetDiscoveryFilter"));
        QVariantMap f;
        f.insert(QStringLiteral("Transport"), QStringLiteral("le"));
        f.insert(QStringLiteral("DuplicateData"), false);
        f.insert("UUIDs", QStringList{QString::fromLatin1(kServiceUuid)});
        filter << f;
        const auto fr = m_bus.call(filter, QDBus::Block, 3000);
        if (fr.type() == QDBusMessage::ErrorMessage && !m_filterWarned) {
            qWarning() << "[BLE Sensor] SetDiscoveryFilter:" << fr.errorName() << fr.errorMessage();
            m_filterWarned = true;
        }
        const auto r = m_bus.call(adapterCall(QStringLiteral("StartDiscovery")), QDBus::Block, 3000);
        if (r.type() == QDBusMessage::ErrorMessage && !r.errorName().endsWith(QStringLiteral("InProgress"))) {
            qWarning() << "[BLE Sensor] StartDiscovery:" << r.errorName() << r.errorMessage();
            return;
        }
        if (!m_discoveryStarted) qInfo() << "[BLE Sensor] Scanning (LE) for" << kDeviceName
                                         << qPrintable(m_wantedAddress.isEmpty() ? QString() : QStringLiteral("address ") + m_wantedAddress);
        if (!m_discoveryStarted) m_scanStartedAt = QDateTime::currentMSecsSinceEpoch();
        m_discoveryStarted = true;
    }
    void stopDiscovery()
    {
        if (!m_discoveryStarted) return;
        m_bus.call(adapterCall(QStringLiteral("StopDiscovery")), QDBus::Block, 3000);
        m_discoveryStarted = false;
    }

    // Every 2 s: find/connect the ESP32, find its characteristics, and drop
    // the link if BlueZ says it is gone or no data arrived for a while.
    void tick()
    {
        ManagedObjects objects;
        if (m_connected) {
            if (!managedObjects(objects)) return;
            if (!deviceConnected(objects)) { resetConnection("ESP32 disconnected"); return; }
            if (!m_lastAny.isValid() || m_lastAny.elapsed() > 15000) { resetConnection("no sensor data for 15 s"); return; }
            return;
        }
        if (m_connecting) return;
        const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
        if (nowMs < m_retryAtMs) return;   // back off, keep radio quiet
        // Limit discovery for an absent board to 4 seconds per 64 seconds.
        if (m_discoveryStarted && nowMs - m_scanStartedAt >= 4000) { stopDiscovery(); m_nextScanAt = nowMs + 60000; }
        if (!m_discoveryStarted && nowMs < m_nextScanAt) return;

        // Only new ESP32 discovery is deferred. Leave live telemetry and other clients alone.
        if (defer.load()) {
            if (!pausedDiscovery) qInfo() << "[BLE Sensor] Discovery deferred for speaker playback";
            pausedDiscovery = true;
            stopDiscovery();
            return;
        }
        pausedDiscovery = false;
        ensureDiscovery();
        if (!managedObjects(objects)) return;
        int seen = 0;
        QString candidate;
        bool connected = false;
        for (auto it = objects.cbegin(); it != objects.cend(); ++it) {
            const auto dev = it.value().value(QStringLiteral("org.bluez.Device1"));
            if (dev.isEmpty()) continue;
            const QString address = unwrap(dev.value(QStringLiteral("Address"))).toString().toUpper();
            ++seen;
            bool advertisesService = false;
            for (const auto &uuid : unwrap(dev.value(QStringLiteral("UUIDs"))).toStringList())
                advertisesService |= uuid.compare(QString::fromLatin1(kServiceUuid), Qt::CaseInsensitive) == 0;
            if (!advertisesService || dev.value("Blocked").toBool() ||
                !it.key().path().startsWith("/org/bluez/hci0/dev_") ||
                (!m_wantedAddress.isEmpty() && address != m_wantedAddress)) continue;
            // Only connect while the ESP32 is actually advertising (BlueZ keeps RSSI only then).
            if (!unwrap(dev.value(QStringLiteral("Connected"))).toBool() && !dev.contains(QStringLiteral("RSSI"))) continue;
            if (!candidate.isEmpty()) {
                qWarning() << "[BLE Sensor] Multiple sensors present, set VISTEON_SENSOR_MAC";
                return;
            }
            candidate = it.key().path();
            connected = dev.value("Connected").toBool();
        }
        if (!candidate.isEmpty()) {
            m_devicePath = candidate;
            stopDiscovery();
            m_connecting = true;
            qInfo() << "[BLE Sensor] Found" << kDeviceName << "- connecting";
            m_scanTicks = 0;
            m_locateAttempts = 0;
            if (connected) {
                QTimer::singleShot(500, this, [this] { locateCharacteristics(); });
                return;
            }
            // LE connects often fail while the adapter is scanning, so stop our
            // scan first. Connect asynchronously so WebSocket updates keep flowing.
            QDBusMessage call = QDBusMessage::createMethodCall(QString::fromLatin1(kBus), m_devicePath,
                QStringLiteral("org.bluez.Device1"), QStringLiteral("Connect"));
            auto *watcher = new QDBusPendingCallWatcher(m_bus.asyncCall(call, 20000), this);
            connect(watcher, &QDBusPendingCallWatcher::finished, this, [this](QDBusPendingCallWatcher *w) {
                w->deleteLater();
                const QDBusMessage reply = w->reply();
                if (reply.type() == QDBusMessage::ErrorMessage &&
                    !reply.errorName().endsWith(QStringLiteral("AlreadyConnected"))) {
                    qWarning() << "[BLE Sensor] Connect failed:" << reply.errorName() << reply.errorMessage();
                    m_devicePath.clear();
                    m_connecting = false;
                    m_failCount = qMin(m_failCount + 1, 6);
                    m_retryAtMs = QDateTime::currentMSecsSinceEpoch() + 5000 * m_failCount;
                    stopDiscovery();
                    return;
                }
                m_failCount = 0;
                QTimer::singleShot(1000, this, [this] { locateCharacteristics(); });
            });
            return;
        }
        if (++m_scanTicks % 15 == 0)   // every ~30 s
            qInfo() << "[BLE Sensor] Still scanning;" << seen << "Bluetooth devices known to BlueZ, no"
                    << kDeviceName << "yet. Is the ESP32 powered and not connected to another app?";
    }

    void locateCharacteristics()
    {
        if (m_devicePath.isEmpty()) { m_connecting = false; return; }
        ManagedObjects objects;
        if (!managedObjects(objects)) { retryLocate(); return; }
        QString servicePath;
        for (auto it = objects.cbegin(); it != objects.cend(); ++it) {
            const auto props = it.value().value(QStringLiteral("org.bluez.GattService1"));
            if (props.isEmpty()) continue;
            if (unwrap(props.value(QStringLiteral("UUID"))).toString().compare(
                    QString::fromLatin1(kServiceUuid), Qt::CaseInsensitive) == 0 &&
                unwrap(props.value(QStringLiteral("Device"))).value<QDBusObjectPath>().path() == m_devicePath) {
                servicePath = it.key().path();
                break;
            }
        }
        if (servicePath.isEmpty()) { retryLocate(); return; }

        m_characteristics.clear();
        for (auto it = objects.cbegin(); it != objects.cend(); ++it) {
            const auto props = it.value().value(QStringLiteral("org.bluez.GattCharacteristic1"));
            if (props.isEmpty()) continue;
            if (unwrap(props.value(QStringLiteral("Service"))).value<QDBusObjectPath>().path() != servicePath) continue;
            const QString uuid = unwrap(props.value(QStringLiteral("UUID"))).toString().toLower();
            if (uuid == QLatin1String(kFuelUuid)) m_characteristics.insert(it.key().path(), Kind::Fuel);
            else if (uuid == QLatin1String(kBatteryPercentUuid)) m_characteristics.insert(it.key().path(), Kind::BatteryPercent);
            else if (uuid == QLatin1String(kBatteryVoltageUuid)) m_characteristics.insert(it.key().path(), Kind::BatteryVoltage);
            else if (uuid == QLatin1String(kCsvUuid)) m_characteristics.insert(it.key().path(), Kind::Csv);
        }
        m_dht = m_characteristics.values().contains(Kind::BatteryPercent) &&
                m_characteristics.values().contains(Kind::Fuel) &&
                !m_characteristics.values().contains(Kind::BatteryVoltage);
        const bool separate = m_characteristics.values().contains(Kind::Fuel) &&
                              m_characteristics.values().contains(Kind::BatteryVoltage);
        const bool csv = m_characteristics.values().contains(Kind::Csv);
        if (!separate && !csv && !m_dht) { m_characteristics.clear(); retryLocate(); return; }

        for (auto it = m_characteristics.cbegin(); it != m_characteristics.cend(); ++it) {
            auto notifyCall = QDBusMessage::createMethodCall(kBus, it.key(),
                "org.bluez.GattCharacteristic1", "StartNotify");
            const auto notify = m_bus.call(notifyCall, QDBus::Block, 1500);
            if (notify.type() == QDBusMessage::ErrorMessage)
                qWarning() << "[BLE Sensor] StartNotify failed on" << it.key() << notify.errorMessage();
            m_bus.connect(QString::fromLatin1(kBus), it.key(),
                QStringLiteral("org.freedesktop.DBus.Properties"), QStringLiteral("PropertiesChanged"),
                this, SLOT(onPropertiesChanged(QString,QVariantMap,QStringList,QDBusMessage)));
        }
        qInfo() << "[BLE Sensor] Connected; reading"
                << (m_dht ? "independent fuel, charge and temperature" : separate ? "fuel / battery % / voltage text characteristics" : "ADC1 CSV characteristic");
        m_connecting = false;
        m_connected = true;
        m_lastAny.start();
        m_readTimer.start();
        readAll();
    }

    void retryLocate()
    {
        if (++m_locateAttempts > 15) { resetConnection("sensor service not found"); return; }
        QTimer::singleShot(1000, this, [this] { locateCharacteristics(); });
    }

private slots:
    void onPropertiesChanged(const QString &interface, const QVariantMap &changed, const QStringList &,
                             const QDBusMessage &message)
    {
        if (interface != QStringLiteral("org.bluez.GattCharacteristic1") || !changed.contains(QStringLiteral("Value"))) return;
        const auto it = m_characteristics.constFind(message.path());
        if (it == m_characteristics.cend()) return;
        handleValue(it.value(), toBytes(changed.value(QStringLiteral("Value"))));
    }

private:
    void readAll()
    {
        if (m_reading || !m_connected) return;
        m_readQueue = m_characteristics.keys();
        m_reading = true;
        readNext();
    }

    void readNext()
    {
        if (!m_connected || m_readQueue.isEmpty()) { m_reading = false; return; }
        const auto path = m_readQueue.takeFirst();
        const auto generation = m_readGeneration;
        auto read = QDBusMessage::createMethodCall(kBus, path,
            "org.bluez.GattCharacteristic1", "ReadValue");
        read << QVariantMap{};
        auto *watcher = new QDBusPendingCallWatcher(m_bus.asyncCall(read, 1500), this);
        connect(watcher, &QDBusPendingCallWatcher::finished, this,
                [this, path, generation](QDBusPendingCallWatcher *call) {
            const QDBusMessage reply = call->reply();
            call->deleteLater();
            if (generation != m_readGeneration) return;
            if (reply.type() == QDBusMessage::ErrorMessage) {
                // BlueZ reports a lost link as org.bluez.Error.Failed "Not connected".
                if (reply.errorMessage().contains(QStringLiteral("Not connected"), Qt::CaseInsensitive) ||
                    reply.errorName().contains(QStringLiteral("NotConnected"))) {
                    resetConnection("read failed: not connected");
                    return;
                }
            } else if (m_characteristics.contains(path) && !reply.arguments().isEmpty()) {
                handleValue(m_characteristics.value(path), toBytes(reply.arguments().first()));
            }
            readNext();
        });
    }

    static bool number(const QByteArray &bytes, double &out)
    {
        QByteArray text = bytes;
        const int nul = text.indexOf('\0');
        if (nul >= 0 && nul != text.size() - 1) return false;
        if (nul >= 0) text.truncate(nul);
        bool ok = false;
        out = text.trimmed().toDouble(&ok);
        return ok && std::isfinite(out);
    }

    void handleValue(Kind kind, const QByteArray &bytes)
    {
        double v = 0;
        switch (kind) {
        case Kind::Fuel:
            m_fuelAt.invalidate();
            if (number(bytes, v) && v >= 0 && v <= 100) { m_fuel = v; m_fuelAt.start(); m_lastAny.start(); }
            break;
        case Kind::BatteryPercent:
            m_batteryPercentAt.invalidate();
            if (number(bytes, v) && v >= 0 && v <= 100) { m_batteryPercent = v; m_batteryPercentAt.start(); m_lastAny.start(); }
            break;
        case Kind::BatteryVoltage:
            if (number(bytes, v) && v >= 0 && v <= 19) { m_battery = v; m_batteryAt.start(); m_lastAny.start(); }
            break;
        case Kind::Csv:
            if (m_dht && !bytes.startsWith("ADC1,")) {
                m_tempAt.invalidate();
                if (number(bytes,v) && v>=-40 && v<=80) {
                    m_temp=v; m_tempAt.start(); m_lastAny.start();
                }
            } else parseCsv(bytes);
            break;
        }
    }

    void parseCsv(const QByteArray &bytes)
    {
        // ADC1,fuel,battery_voltage,speed,raw_fuel (former Serial protocol)
        const auto fields = bytes.trimmed().split(',');
        if (fields.size() != 5 || fields[0] != "ADC1") return;
        bool okFuel=false, okBattery=false, okSpeed=false, okRaw=false;
        const double fuel=fields[1].toDouble(&okFuel), battery=fields[2].toDouble(&okBattery);
        const double speed=fields[3].toDouble(&okSpeed), raw=fields[4].toDouble(&okRaw);
        Q_UNUSED(speed);
        if (!okFuel || !okBattery || !okSpeed || !okRaw || !std::isfinite(fuel) ||
            !std::isfinite(battery) || !std::isfinite(raw) || fuel<0 || fuel>100 ||
            raw<0 || raw>100 || battery<0 || battery>19) return;
        m_fuel=fuel; m_battery=battery; m_rawFuel=raw;
        m_fuelAt.start(); m_batteryAt.start(); m_rawFuelAt.start(); m_lastAny.start();
    }

    void resetConnection(const char *why)
    {
        m_readTimer.stop();
        ++m_readGeneration;
        m_readQueue.clear();
        m_reading = false;
        for (auto it = m_characteristics.cbegin(); it != m_characteristics.cend(); ++it)
            m_bus.disconnect(QString::fromLatin1(kBus), it.key(),
                QStringLiteral("org.freedesktop.DBus.Properties"), QStringLiteral("PropertiesChanged"),
                this, SLOT(onPropertiesChanged(QString,QVariantMap,QStringList,QDBusMessage)));
        m_characteristics.clear();
        m_connected = false;
        m_connecting = false;
        m_devicePath.clear();
        m_tempAt.invalidate(); m_fuelAt.invalidate(); m_batteryAt.invalidate(); m_rawFuelAt.invalidate();
        m_batteryPercentAt.invalidate(); m_lastAny.invalidate();
        qWarning() << "[BLE Sensor]" << why << "- scanning for ESP32 again";
    }

    bool m_dht=false;
    QElapsedTimer m_tempAt;
    double m_temp=0;
    const std::atomic_bool &defer;
    bool pausedDiscovery = false;
    QTimer m_scanTimer, m_readTimer;
    QString m_devicePath;
    QStringList m_readQueue;
    quint64 m_readGeneration = 0;
    bool m_reading = false;
    QMap<QString, Kind> m_characteristics;
    QDBusConnection m_bus = QDBusConnection::connectToBus(QDBusConnection::SystemBus, QStringLiteral("visteon-ble-sensor"));
    QString m_wantedAddress = qEnvironmentVariable("VISTEON_SENSOR_MAC").trimmed().toUpper();
    bool m_discoveryStarted=false, m_connected=false, m_connecting=false, m_filterWarned=false;
    int m_locateAttempts=0, m_scanTicks=0, m_failCount=0;
    qint64 m_retryAtMs=0, m_scanStartedAt=0, m_nextScanAt=0;
    QElapsedTimer m_fuelAt, m_batteryAt, m_rawFuelAt, m_batteryPercentAt, m_lastAny;
    double m_fuel=0.0, m_rawFuel=0.0, m_battery=0.0, m_batteryPercent=0.0;
};

// Keep potentially slow BlueZ calls off the gateway's 50 ms heartbeat.
class BleSensorTelemetry final : public QThread {
public:
    void setPlaying(bool value) { playing.store(value); }
    ~BleSensorTelemetry() override {
        quit();
        wait();
    }

    QJsonObject snapshot() const {
        QMutexLocker lock(&mutex);
        if (!updated.isValid() || updated.elapsed() >= 1000)
            return {{"sensor_valid", false}};
        return latest;
    }

private:
    void run() override {
        BleSensorReader reader(playing);
        QTimer publish;
        connect(&publish, &QTimer::timeout, &reader, [&] {
            QJsonObject data{{"sensor_valid", reader.valid()}};
            if (reader.hasFuel()) data["fuel"]=reader.fuel();
            if (reader.hasBatteryPercent()) data["battery_percent"]=reader.batteryPercent();
            if (reader.hasTemperature()) data["temperature_c"]=reader.temperature();
            if (reader.valid()) {
                data["fuel"] = reader.fuel();
                data["battery"] = reader.battery();
                if (reader.hasRawFuel()) data["fuel_raw"] = reader.rawFuel();
                if (reader.hasBatteryPercent()) data["battery_percent"] = reader.batteryPercent();
            }
            QMutexLocker lock(&mutex);
            latest = data;
            updated.start();
        });
        publish.start(200);
        exec();
    }

    std::atomic_bool playing{false};
    mutable QMutex mutex;
    QElapsedTimer updated;
    QJsonObject latest;
};
