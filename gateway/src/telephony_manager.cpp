#include "telephony_manager.h"

#include <QDBusArgument>
#include <QDBusConnectionInterface>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDateTime>
#include <QDebug>
#include <QRegularExpression>

TelephonyManager::TelephonyManager(const BluetoothManager &bt, QObject *parent)
    : QObject(parent),
      bluetooth(bt),
      bus(QDBusConnection::systemBus())
{
    connect(&pollTimer, &QTimer::timeout, this, &TelephonyManager::poll);
    pollTimer.start(2000);
    QTimer::singleShot(250, this, &TelephonyManager::poll);
}

QJsonObject TelephonyManager::snapshot() const
{
    auto data = state.snapshot(QDateTime::currentMSecsSinceEpoch());
    data["dial_target"] = dialTarget();
    if (dialTarget().isEmpty()) data["recent_calls"] = QJsonArray{};
    data["dial_pending"] = dialPending;
    data["dial_status"] = dialStatus;
    return data;
}

QString TelephonyManager::dialTarget() const
{
    const QString path = bluetooth.peer();
    if (ofonoOwner.isEmpty() || path.isEmpty() || !activeModemPath.endsWith(path, Qt::CaseInsensitive))
        return {};
    return activeModemPath;
}

void TelephonyManager::dial(const QString &number, const QString &target)
{
    static const QRegularExpression allowed(QStringLiteral("\\A\\+?[0-9]{1,15}\\z"));
    if (dialPending || state.hasActiveCall()) return;
    if (target.isEmpty() || target != dialTarget() || !allowed.match(number).hasMatch()) {
        dialStatus = QStringLiteral("Check the number and connected music phone.");
        return;
    }
    auto message = QDBusMessage::createMethodCall(ofonoOwner, target,
        QStringLiteral("org.ofono.VoiceCallManager"), QStringLiteral("Dial"));
    message << number << QStringLiteral("default");
    dialPending = true;
    dialStatus = QStringLiteral("Calling…");
    auto *watch = new QDBusPendingCallWatcher(bus.asyncCall(message, 30000), this);
    connect(watch, &QDBusPendingCallWatcher::finished, this, [this](QDBusPendingCallWatcher *reply) {
        QDBusPendingReply<QDBusObjectPath> result = *reply;
        reply->deleteLater();
        dialPending = false;
        dialStatus = result.isError() ? QStringLiteral("Phone could not start the call.") : QString();
    });
}

void TelephonyManager::answerCall()
{
    invokeCallMethod(QStringLiteral("Answer"), false);
}

void TelephonyManager::rejectCall()
{
    invokeCallMethod(QStringLiteral("Hangup"), true);
}

void TelephonyManager::hangupCall()
{
    invokeCallMethod(QStringLiteral("Hangup"), false);
}

bool TelephonyManager::setAudioMode(const QString &mode)
{
    const bool ok = state.setAudioMode(mode);
    qInfo() << "[Telephony] Audio mode request:" << mode << "->" << state.currentAudioMode()
            << (ok ? "accepted" : "rejected");
    return ok;
}

void TelephonyManager::invokeCallMethod(const QString &method, bool markRejected)
{
    const QString callPath = state.activeCallPath();
    if (ofonoOwner.isEmpty() || callPath.isEmpty())
        return;

    if (markRejected)
        state.markLocallyRejected(callPath);

    const auto request = QDBusMessage::createMethodCall(
        ofonoOwner, callPath, QStringLiteral("org.ofono.VoiceCall"), method);
    auto *watch = new QDBusPendingCallWatcher(bus.asyncCall(request, 5000), this);
    connect(watch, &QDBusPendingCallWatcher::finished, this, [method](QDBusPendingCallWatcher *call) {
        QDBusPendingReply<> reply = *call;
        call->deleteLater();
        if (reply.isError())
            qWarning() << "[Telephony]" << method << "failed:" << reply.error().name() << reply.error().message();
        else
            qInfo() << "[Telephony]" << method << "accepted";
    });
}

void TelephonyManager::poll()
{
    probeMicrophone();

    if (!bus.isConnected() || !bus.interface()) {
        bindModem({});
        state.setServiceAvailable(false, QStringLiteral("System D-Bus unavailable"));
        return;
    }

    const auto ownerReply = bus.interface()->serviceOwner(QStringLiteral("org.ofono"));
    if (!ownerReply.isValid() || ownerReply.value().isEmpty()) {
        ofonoOwner.clear();
        bindModem({});
        state.setServiceAvailable(false, QStringLiteral("oFono telephony service not running"));
        return;
    }

    ofonoOwner = ownerReply.value();
    queryModems();
}

bool TelephonyManager::modemMatchesApprovedPhone(const QString &modemPath) const
{
    if (!modemPath.startsWith(QStringLiteral("/hfp/")))
        return false;
    const QString musicPath = bluetooth.approvedAudioPath(false);
    const QString navPath = bluetooth.peer();
    if (!musicPath.isEmpty() && modemPath.endsWith(musicPath, Qt::CaseInsensitive))
        return true;
    if (!navPath.isEmpty() && modemPath.endsWith(navPath, Qt::CaseInsensitive))
        return true;
    return false;
}

void TelephonyManager::queryModems()
{
    if (modemQueryInFlight || ofonoOwner.isEmpty())
        return;

    modemQueryInFlight = true;
    const auto request = QDBusMessage::createMethodCall(
        ofonoOwner, QStringLiteral("/"), QStringLiteral("org.ofono.Manager"), QStringLiteral("GetModems"));
    auto *watch = new QDBusPendingCallWatcher(bus.asyncCall(request, 3000), this);
    connect(watch, &QDBusPendingCallWatcher::finished, this, [this](QDBusPendingCallWatcher *call) {
        modemQueryInFlight = false;
        const QDBusMessage reply = call->reply();
        call->deleteLater();

        if (reply.type() == QDBusMessage::ErrorMessage || reply.arguments().isEmpty()) {
            bindModem({});
            state.setServiceAvailable(false, QStringLiteral("Unable to query oFono modems"));
            return;
        }

        QString matchedModem;
        const QDBusArgument arg = reply.arguments().at(0).value<QDBusArgument>();
        arg.beginArray();
        while (!arg.atEnd()) {
            QDBusObjectPath path;
            QVariantMap props;
            arg.beginStructure();
            arg >> path >> props;
            arg.endStructure();

            const bool online = props.value(QStringLiteral("Online")).toBool();
            const QStringList interfaces = props.value(QStringLiteral("Interfaces")).toStringList();
            const bool hasVoice = interfaces.contains(QStringLiteral("org.ofono.VoiceCallManager"));
            if (online && hasVoice && modemMatchesApprovedPhone(path.path())) {
                matchedModem = path.path();
                break;
            }
        }
        arg.endArray();

        if (matchedModem.isEmpty()) {
            bindModem({});
            state.setServiceAvailable(false, QStringLiteral("Waiting for approved phone HFP connection"));
            return;
        }

        const bool changed = (matchedModem != activeModemPath);
        bindModem(matchedModem);
        state.setServiceAvailable(true, state.currentAudioMode() == QStringLiteral("handsfree")
                                            ? QStringLiteral("Hands-free call audio on cluster")
                                            : QStringLiteral("Call audio on phone"));
        if (changed)
            queryCalls(matchedModem);
    });
}

void TelephonyManager::bindModem(const QString &modemPath)
{
    if (activeModemPath == modemPath)
        return;

    if (!activeModemPath.isEmpty()) {
        bus.disconnect(QStringLiteral("org.ofono"), activeModemPath,
                       QStringLiteral("org.ofono.VoiceCallManager"), QStringLiteral("CallAdded"),
                       this, SLOT(onCallAdded(QDBusObjectPath,QVariantMap)));
        bus.disconnect(QStringLiteral("org.ofono"), activeModemPath,
                       QStringLiteral("org.ofono.VoiceCallManager"), QStringLiteral("CallRemoved"),
                       this, SLOT(onCallRemoved(QDBusObjectPath)));
    }

    unbindCallSignals();
    state.clearActiveCall();
    state.clearRecentCalls();
    activeModemPath = modemPath;

    if (!activeModemPath.isEmpty()) {
        bus.connect(QStringLiteral("org.ofono"), activeModemPath,
                    QStringLiteral("org.ofono.VoiceCallManager"), QStringLiteral("CallAdded"),
                    this, SLOT(onCallAdded(QDBusObjectPath,QVariantMap)));
        bus.connect(QStringLiteral("org.ofono"), activeModemPath,
                    QStringLiteral("org.ofono.VoiceCallManager"), QStringLiteral("CallRemoved"),
                    this, SLOT(onCallRemoved(QDBusObjectPath)));
        qInfo() << "[Telephony] Bound HFP modem:" << activeModemPath;
    }
}

void TelephonyManager::queryCalls(const QString &modemPath)
{
    if (callsQueryInFlight || ofonoOwner.isEmpty() || modemPath.isEmpty())
        return;

    callsQueryInFlight = true;
    const auto request = QDBusMessage::createMethodCall(
        ofonoOwner, modemPath, QStringLiteral("org.ofono.VoiceCallManager"), QStringLiteral("GetCalls"));
    auto *watch = new QDBusPendingCallWatcher(bus.asyncCall(request, 3000), this);
    connect(watch, &QDBusPendingCallWatcher::finished, this, [this, modemPath](QDBusPendingCallWatcher *call) {
        callsQueryInFlight = false;
        const QDBusMessage reply = call->reply();
        call->deleteLater();
        if (modemPath != activeModemPath || reply.type() == QDBusMessage::ErrorMessage || reply.arguments().isEmpty())
            return;

        const QDBusArgument arg = reply.arguments().at(0).value<QDBusArgument>();
        arg.beginArray();
        while (!arg.atEnd()) {
            QDBusObjectPath path;
            QVariantMap props;
            arg.beginStructure();
            arg >> path >> props;
            arg.endStructure();
            onCallAdded(path, props);
            break;
        }
        arg.endArray();
    });
}

void TelephonyManager::bindCallSignals(const QString &callPath)
{
    if (trackedCallPath == callPath)
        return;
    unbindCallSignals();
    trackedCallPath = callPath;
    if (!trackedCallPath.isEmpty()) {
        bus.connect(QStringLiteral("org.ofono"), trackedCallPath,
                    QStringLiteral("org.ofono.VoiceCall"), QStringLiteral("PropertyChanged"),
                    this, SLOT(onCallPropertyChanged(QString,QDBusVariant)));
    }
}

void TelephonyManager::unbindCallSignals()
{
    if (!trackedCallPath.isEmpty()) {
        bus.disconnect(QStringLiteral("org.ofono"), trackedCallPath,
                       QStringLiteral("org.ofono.VoiceCall"), QStringLiteral("PropertyChanged"),
                       this, SLOT(onCallPropertyChanged(QString,QDBusVariant)));
        trackedCallPath.clear();
    }
}

void TelephonyManager::onCallAdded(const QDBusObjectPath &path, const QVariantMap &props)
{
    const QString callPath = path.path();
    const QString number = props.value(QStringLiteral("LineIdentification")).toString();
    const QString name = props.value(QStringLiteral("Name")).toString();
    const QString callState = props.value(QStringLiteral("State")).toString();

    state.onCallAdded(callPath, number, name, callState, QDateTime::currentMSecsSinceEpoch());
    bindCallSignals(callPath);
    qInfo() << "[Telephony] Call added:" << callState;
}

void TelephonyManager::onCallRemoved(const QDBusObjectPath &path)
{
    const QString callPath = path.path();
    state.onCallRemoved(callPath, QDateTime::currentMSecsSinceEpoch());
    if (trackedCallPath == callPath)
        unbindCallSignals();
    qInfo() << "[Telephony] Call removed";
}

void TelephonyManager::onCallPropertyChanged(const QString &name, const QDBusVariant &value)
{
    if (trackedCallPath.isEmpty())
        return;
    if (name == QStringLiteral("State")) {
        const QString newState = value.variant().toString();
        state.onCallStateChanged(trackedCallPath, newState, QDateTime::currentMSecsSinceEpoch());
        qInfo() << "[Telephony] Call state changed:" << newState;
        if (!state.hasActiveCall())
            unbindCallSignals();
    }
}

void TelephonyManager::probeMicrophone()
{
    if (micProcess && micProcess->state() != QProcess::NotRunning)
        return;

    if (!micProcess) {
        micProcess = new QProcess(this);
        connect(micProcess, &QProcess::finished, this, [this](int exitCode, QProcess::ExitStatus status) {
            if (status != QProcess::NormalExit || exitCode != 0) {
                state.setMicAvailable(false);
                return;
            }
            const QString output = QString::fromUtf8(micProcess->readAllStandardOutput());
            bool hasPhysicalMic = false;
            const QStringList lines = output.split(QLatin1Char('\n'), Qt::SkipEmptyParts);
            for (const QString &line : lines) {
                const QStringList cols = line.split(QLatin1Char('\t'), Qt::SkipEmptyParts);
                if (cols.size() >= 2 && !cols.at(1).endsWith(QStringLiteral(".monitor"))) {
                    hasPhysicalMic = true;
                    break;
                }
            }
            state.setMicAvailable(hasPhysicalMic);
        });
        connect(micProcess, &QProcess::errorOccurred, this, [this](QProcess::ProcessError) {
            state.setMicAvailable(false);
        });
    }

    micProcess->start(QStringLiteral("pactl"), {QStringLiteral("list"), QStringLiteral("short"), QStringLiteral("sources")});
}
