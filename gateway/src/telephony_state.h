#pragma once

#include <QJsonArray>
#include <QJsonObject>
#include <QList>
#include <QString>
#include <QtGlobal>

struct CallLogEntry {
    QString number;
    QString name;
    QString direction; // "incoming" or "outgoing"
    QString outcome;   // "answered", "missed", "rejected", "outgoing", "unanswered"
    qint64 durationSec = 0;
    qint64 timestampMs = 0;
};

struct ActiveCall {
    QString path;
    QString number;
    QString name;
    QString state;     // "incoming", "waiting", "dialing", "alerting", "active", "held"
    QString direction; // "incoming" or "outgoing"
    qint64 startedMs = 0;
    qint64 answeredMs = 0;
    bool locallyRejected = false;
};

// Volatile telephony state and session call log. Never persisted to disk.
class TelephonyState {
public:
    void clearRecentCalls() { recentCalls.clear(); }
    static constexpr int kMaxRecentCalls = 20;

    static bool isHfpUuid(const QString &uuid)
    {
        const QString lower = uuid.trimmed().toLower();
        return lower == QStringLiteral("0000111e-0000-1000-8000-00805f9b34fb") ||
               lower == QStringLiteral("0000111f-0000-1000-8000-00805f9b34fb");
    }

    void setServiceAvailable(bool ready, const QString &reason = {})
    {
        available = ready;
        if (!ready) {
            hasCall = false;
            currentCall = ActiveCall{};
            status = reason.isEmpty() ? QStringLiteral("Telephony service unavailable") : reason;
        } else if (!reason.isEmpty()) {
            status = reason;
        } else {
            status = QStringLiteral("Ready");
        }
    }

    void setMicAvailable(bool present)
    {
        micAvailable = present;
        if (!micAvailable && audioMode == QStringLiteral("handsfree")) {
            audioMode = QStringLiteral("phone");
            status = QStringLiteral("USB microphone disconnected; using phone audio");
        }
    }

    bool setAudioMode(const QString &mode)
    {
        const QString normalized = mode.trimmed().toLower();
        if (normalized == QStringLiteral("phone")) {
            audioMode = QStringLiteral("phone");
            status = QStringLiteral("Call audio on phone");
            return true;
        }
        if (normalized == QStringLiteral("handsfree")) {
            if (!micAvailable) {
                status = QStringLiteral("No USB microphone detected; using phone audio");
                return false;
            }
            audioMode = QStringLiteral("handsfree");
            status = QStringLiteral("Hands-free call audio on cluster");
            return true;
        }
        status = QStringLiteral("Unsupported call audio mode");
        return false;
    }

    void onCallAdded(const QString &path, const QString &number, const QString &name,
                     const QString &state, qint64 nowMs)
    {
        if (path.isEmpty())
            return;
        const QString normalizedState = state.trimmed().toLower();
        ActiveCall call;
        call.path = path;
        call.number = number.trimmed().isEmpty() ? QStringLiteral("Unknown") : number.trimmed();
        call.name = name.trimmed();
        call.state = normalizedState;
        call.direction = (normalizedState == QStringLiteral("dialing") ||
                          normalizedState == QStringLiteral("alerting"))
                             ? QStringLiteral("outgoing")
                             : QStringLiteral("incoming");
        call.startedMs = nowMs;
        if (normalizedState == QStringLiteral("active"))
            call.answeredMs = nowMs;
        currentCall = call;
        hasCall = true;
    }

    void onCallStateChanged(const QString &path, const QString &state, qint64 nowMs)
    {
        if (!hasCall || currentCall.path != path)
            return;
        const QString normalizedState = state.trimmed().toLower();
        currentCall.state = normalizedState;
        if (normalizedState == QStringLiteral("active") && currentCall.answeredMs == 0)
            currentCall.answeredMs = nowMs;
        if (normalizedState == QStringLiteral("disconnected"))
            onCallRemoved(path, nowMs);
    }

    void markLocallyRejected(const QString &path)
    {
        if (hasCall && currentCall.path == path)
            currentCall.locallyRejected = true;
    }

    void onCallRemoved(const QString &path, qint64 nowMs)
    {
        if (!hasCall || currentCall.path != path)
            return;

        CallLogEntry entry;
        entry.number = currentCall.number;
        entry.name = currentCall.name;
        entry.direction = currentCall.direction;
        entry.timestampMs = currentCall.startedMs > 0 ? currentCall.startedMs : nowMs;

        if (currentCall.answeredMs > 0) {
            entry.durationSec = qMax<qint64>(0, (nowMs - currentCall.answeredMs) / 1000);
            entry.outcome = (currentCall.direction == QStringLiteral("outgoing"))
                                ? QStringLiteral("outgoing")
                                : QStringLiteral("answered");
        } else if (currentCall.locallyRejected) {
            entry.outcome = QStringLiteral("rejected");
        } else if (currentCall.direction == QStringLiteral("outgoing")) {
            entry.outcome = QStringLiteral("unanswered");
        } else {
            entry.outcome = QStringLiteral("missed");
        }

        recentCalls.prepend(entry);
        while (recentCalls.size() > kMaxRecentCalls)
            recentCalls.removeLast();

        hasCall = false;
        currentCall = ActiveCall{};
    }

    void clearActiveCall()
    {
        hasCall = false;
        currentCall = ActiveCall{};
    }

    bool hasActiveCall() const { return hasCall; }
    QString activeCallPath() const { return hasCall ? currentCall.path : QString{}; }
    QString currentAudioMode() const { return audioMode; }
    bool isMicAvailable() const { return micAvailable; }

    QJsonObject snapshot(qint64 nowMs) const
    {
        QJsonObject out{
            {QStringLiteral("available"), available},
            {QStringLiteral("mic_available"), micAvailable},
            {QStringLiteral("audio_mode"), audioMode},
            {QStringLiteral("status"), status},
            {QStringLiteral("has_active_call"), hasCall}
        };

        if (hasCall) {
            const qint64 duration = currentCall.answeredMs > 0
                                        ? qMax<qint64>(0, (nowMs - currentCall.answeredMs) / 1000)
                                        : 0;
            out.insert(QStringLiteral("active_call"), QJsonObject{
                {QStringLiteral("path"), currentCall.path},
                {QStringLiteral("number"), currentCall.number},
                {QStringLiteral("name"), currentCall.name},
                {QStringLiteral("state"), currentCall.state},
                {QStringLiteral("direction"), currentCall.direction},
                {QStringLiteral("duration_s"), duration}
            });
        }

        QJsonArray logArray;
        for (const auto &entry : recentCalls) {
            logArray.append(QJsonObject{
                {QStringLiteral("number"), entry.number},
                {QStringLiteral("name"), entry.name},
                {QStringLiteral("direction"), entry.direction},
                {QStringLiteral("outcome"), entry.outcome},
                {QStringLiteral("duration_s"), entry.durationSec},
                {QStringLiteral("timestamp_ms"), entry.timestampMs}
            });
        }
        out.insert(QStringLiteral("recent_calls"), logArray);
        return out;
    }

private:
    bool available = false;
    bool micAvailable = false;
    QString audioMode = QStringLiteral("phone");
    QString status = QStringLiteral("Telephony service unavailable");
    bool hasCall = false;
    ActiveCall currentCall;
    QList<CallLogEntry> recentCalls;
};
