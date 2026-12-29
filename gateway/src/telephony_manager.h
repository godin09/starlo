#pragma once

#include "bluetooth_manager.h"
#include "telephony_state.h"

#include <QDBusConnection>
#include <QDBusObjectPath>
#include <QDBusVariant>
#include <QJsonObject>
#include <QObject>
#include <QProcess>
#include <QString>
#include <QTimer>
#include <QVariantMap>

class TelephonyManager : public QObject {
    Q_OBJECT
public:
    explicit TelephonyManager(const BluetoothManager &bluetooth, QObject *parent = nullptr);

    QJsonObject snapshot() const;
    void dial(const QString &number, const QString &target);
    void answerCall();
    void rejectCall();
    void hangupCall();
    bool setAudioMode(const QString &mode);

private slots:
    void poll();
    void onCallAdded(const QDBusObjectPath &path, const QVariantMap &props);
    void onCallRemoved(const QDBusObjectPath &path);
    void onCallPropertyChanged(const QString &name, const QDBusVariant &value);

private:
    void queryModems();
    void queryCalls(const QString &modemPath);
    void bindModem(const QString &modemPath);
    void bindCallSignals(const QString &callPath);
    void unbindCallSignals();
    void probeMicrophone();
    void invokeCallMethod(const QString &method, bool markRejected);
    bool modemMatchesApprovedPhone(const QString &modemPath) const;

    const BluetoothManager &bluetooth;
    QDBusConnection bus;
    TelephonyState state;
    QTimer pollTimer;
    QProcess *micProcess = nullptr;
    QString ofonoOwner;
    QString activeModemPath;
    QString trackedCallPath;
    bool dialPending = false;
    QString dialStatus;
    QString dialTarget() const;
    bool modemQueryInFlight = false;
    bool callsQueryInFlight = false;
};
