#pragma once
#include <QObject>
#include <QDBusContext>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusObjectPath>
#include <QJsonObject>
#include <QTimer>
#include <QVariant>
#include <functional>
#include "speaker_pair_trace.h"

// Non-default, outgoing-only agent on a separate D-Bus connection. It may
// accept Just Works only for the speaker explicitly selected on the touchscreen.
class SpeakerPairingAgent : public QObject, protected QDBusContext {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "org.bluez.Agent1")
public:
    explicit SpeakerPairingAgent(QString bluezOwner, QObject *parent = nullptr);
    void select(const QString &path) { selected = path; }
    void clear() { selected.clear(); }
    bool registered = false;
public slots:
    void Release();
    void Cancel();
    void RequestConfirmation(const QDBusObjectPath &device, uint passkey);
    void RequestAuthorization(const QDBusObjectPath &device);
    QString RequestPinCode(const QDBusObjectPath &device);
    uint RequestPasskey(const QDBusObjectPath &device);
    void DisplayPinCode(const QDBusObjectPath &device, const QString &pin);
    void DisplayPasskey(const QDBusObjectPath &device, uint passkey, ushort entered);
    void AuthorizeService(const QDBusObjectPath &device, const QString &uuid);
private:
    bool fromBluez();
    void reject();
    void confirmSelected(const QDBusObjectPath &device);
    QString owner, selected;
};

// Numeric-comparison pairing and explicit audio service approval; never authorizes navigation.
class PairingAgent : public QObject, protected QDBusContext {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "org.bluez.Agent1")
public:
    explicit PairingAgent(QString bluezOwner, SpeakerPairTrace &trace, QObject *parent = nullptr);
    ~PairingAgent() override;
    QJsonObject snapshot() const;
    void setAudioPolicy(std::function<bool(const QString &, const QString &)> policy) { audioPolicy = policy; }
    void setSpeakerVerification(std::function<bool(const QString &)> verify) { speakerVerification = verify; }
    bool busy() const { return active || pairInFlight || scanStarting || scanStopping; }
    std::function<bool(const QString &)> activatePhone;
    void begin();
    void beginSpeakerScan();
    void pairPhone(const QString &path);
    void pairSpeaker(const QString &path);
    void stop(const QString &reason = QStringLiteral("Pairing closed"));
    void decide(const QString &token, bool accept);
public slots:
    void Release();
    void Cancel();
    void RequestConfirmation(const QDBusObjectPath &device, uint passkey);
    QString RequestPinCode(const QDBusObjectPath &device);
    uint RequestPasskey(const QDBusObjectPath &device);
    void DisplayPinCode(const QDBusObjectPath &device, const QString &pin);
    void DisplayPasskey(const QDBusObjectPath &device, uint passkey, ushort entered);
    void RequestAuthorization(const QDBusObjectPath &device);
    void AuthorizeService(const QDBusObjectPath &device, const QString &uuid);
private:
    bool fromBluez();
    void reject();
    void replyPending(bool accept);
    void advance(int step, quint64 generation);
    void registerPersistent(int step);
    QDBusMessage managerCall(const QString &method) const;
    QDBusMessage propertyCall(const QString &key, const QVariant &value) const;
    QDBusConnection bus;
    QDBusConnection speakerBus;
    SpeakerPairingAgent *speakerAgent = nullptr;
    bool speakerExported = false;
    void prepareSpeakerScan(int step, quint64 gen);
    QString owner, status, token, passkeyText, devicePath;
    QTimer window, confirmation;
    QDBusMessage pending;
    bool exported = false, active = false, ready = false, waiting = false, attempted = false;
    bool agentReady = false;
    bool speakerMode = false, scanStarting = false, scanning = false;
    bool pairInFlight = false, scanStopping = false;
    QString speakerPath;
    SpeakerPairTrace &speakerTrace;
    QString phonePath;
    bool phoneScanning = false;
    bool phoneConfirmed = false;
    void preparePhoneScan(int step, quint64 gen);
    void stopPhoneScan();
    void verifyPhone(const QString &path, quint64 gen);
    int numericRequests = 0, codeFreeRequests = 0, serviceDenials = 0;
    QDBusMessage adapterCall(const QString &method) const;
    QDBusMessage speakerCall(const QString &method, const QString &path) const;
    void stopScan();
    void requestSpeakerPair(const QString &path, quint64 gen);
    void verifySpeaker(const QString &path, quint64 gen);
    std::function<bool(const QString &)> speakerVerification;
    std::function<bool(const QString &, const QString &)> audioPolicy;
    quint64 generation = 0;
};
