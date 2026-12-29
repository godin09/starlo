#pragma once
#include <QObject>
#include <QTimer>
#include <QElapsedTimer>
#include <QProcess>
#include <QHash>
#include <QJsonDocument>
#include <QJsonArray>
#include <QJsonObject>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDebug>
#include "bluetooth_manager.h"
#include "pairing_agent.h"
#include "audio_stream_match.h"

// Bench audio only: never Connect()/Disconnect() an entire phone (BLE navigation
// may use the same device). Native BlueZ remote-service UUIDs, no shell or trust changes.
class AudioConnectionManager : public QObject {
public:
    AudioConnectionManager(BluetoothManager &manager, PairingAgent &agent, const QString &owner)
        : bt(manager), pairing(agent), bluezOwner(owner), bus(QDBusConnection::systemBus()) {
        clock.start();
        input.address = bt.audioSelection(false);
        output.address = bt.audioSelection(true);
        deadline.setSingleShot(true);
        connect(&deadline, &QTimer::timeout, this, [this]{ process.kill(); });
        connect(&process, &QProcess::errorOccurred, this, [this](QProcess::ProcessError e){
            if (e == QProcess::FailedToStart) { deadline.stop(); phase = Idle; cardsValid = false; loseRoute("pactl unavailable"); }
        });
        connect(&process, QOverload<int,QProcess::ExitStatus>::of(&QProcess::finished), this,
            [this](int code, QProcess::ExitStatus exit){ finished(code == 0 && exit == QProcess::NormalExit); });
        connect(&timer, &QTimer::timeout, this, [this]{ tick(); });
        timer.start(2000);
    }

    QElapsedTimer lastSinkPoll;
    QString lastSinkState;
    bool deferDiscovery() const {
        return deferSensorScan(bt.outputMode() == "bluetooth", lastSinkState,
                               lastSinkPoll.isValid() ? lastSinkPoll.elapsed() : -1);
    }
    QString musicStatus() const { return bt.radio.ready() ? input.status : bt.radio.status(); }
    bool musicReady() const {
        const auto selected = bt.audioSelection(false);
        return speakerReady() && !selected.isEmpty() && input.address == selected &&
               !bt.approvedAudioPath(false).isEmpty() && hasProfile(selected, false);
    }
    QString speakerStatus() const { return bt.radio.ready() ? output.status : bt.radio.status(); }
    QString routingStatus() const { return bt.radio.ready() ? routeStatus : bt.radio.status(); }
    // A phone may send audio only after the approved output has been verified.
    bool speakerReady() const {
        return routeVerifiedAt >= 0 && clock.elapsed() - routeVerifiedAt < 6500 &&
               cardsValid && routeStillSelected() && (bt.outputMode() == "aux" || hasProfile(routeAddress, true)) && !routeSink.isEmpty();
    }
    QJsonObject volumeSnapshot() const {
        const bool available = volumeValid && routeStillSelected() && volumeSink == routeSink;
        return {{"available", available}, {"percent", available ? volumePercent : 0},
                {"muted", available && volumeMuted},
                {"busy", pendingKind != None || phase == ChangeVolume || phase == ChangeMute || phase == VerifyVolume},
                {"status", available ? volumeStatus : QStringLiteral("Waiting for selected speaker")}};
    }
    void requestVolume(int percent) {
        if (percent < 0 || percent > 100 || !canRequest()) return;
        queue(Volume, percent);
    }
    void requestMute(bool mute) {
        if (!canRequest()) return;
        queue(Mute, mute ? 1 : 0);
    }
private:
    struct Role {
        QString address;
        QString status = "Waiting";
        qint64 retryAt = 0, releaseRetryAt = 0;
    };
    enum Phase { Idle, Cards, Sinks, DefaultSink, SetDefault, VerifyDefault, ChangeVolume, ChangeMute, VerifyVolume, Streams, MoveStream };
    enum Command { None, Volume, Mute };
    Command pendingKind = None;
    int pendingValue = 0, volumePercent = 0;
    bool volumeValid = false, volumeMuted = false;
    QString pendingAddress, pendingSink, volumeSink, volumeStatus;
    bool canRequest() const {
        return volumeValid && routeStillSelected() && volumeSink == routeSink &&
               pendingKind == None && phase != ChangeVolume && phase != ChangeMute && phase != VerifyVolume;
    }
    void queue(Command kind, int value) {
        pendingKind = kind; pendingValue = value;
        pendingAddress = routeAddress; pendingSink = routeSink;
        volumeStatus = "Applying audio control";
        // Do not wait for the periodic inventory poll when the process is idle.
        // The selected sink and its approval are checked again by applyPending().
        if (phase == Idle && process.state() == QProcess::NotRunning) applyPending();
    }
    void invalidateVolume() {
        volumeValid = false; pendingKind = None;
    }
    // Only use actual per-channel values from the selected PipeWire/Pulse sink.
    bool readVolume(const QJsonObject &sink) {
        const auto channels = sink.value("volume").toObject();
        if (channels.isEmpty() || !sink.value("mute").isBool()) return false;
        double sum = 0;
        for (auto it = channels.begin(); it != channels.end(); ++it) {
            const auto v = it.value().toObject().value("value");
            if (!v.isDouble() || v.toDouble() < 0 || v.toDouble() > 2147483647.0) return false;
            sum += v.toDouble();
        }
        volumePercent = qRound(sum * 100.0 / (65536.0 * channels.size()));
        volumeMuted = sink.value("mute").toBool();
        return true;
    }
    void applyPending() {
        if (pendingKind == None) return;
        const auto kind = pendingKind;
        pendingKind = None;
        if (!routeStillSelected() || !volumeValid || pendingAddress != routeAddress || pendingSink != routeSink) return;
        if (kind == Volume) run(ChangeVolume, {"set-sink-volume", routeSink, QString::number(pendingValue) + "%"});
        else run(ChangeMute, {"set-sink-mute", routeSink, QString::number(pendingValue)});
    }
    BluetoothManager &bt;
    PairingAgent &pairing;
    QString bluezOwner;
    QDBusConnection bus;
    QTimer timer, deadline;
    QElapsedTimer clock;
    QProcess process;
    QHash<QString,QString> profiles;
    bool cardsValid = false, dbusBusy = false, preferOutput = true;
    Phase phase = Idle;
    Role input, output;
    QString routeAddress, routeSink, routeStatus = "Waiting for approved speaker";
    QStringList streamsToMove;
    int routeSinkIndex = -1;
    static QString auxSink() { return QStringLiteral("alsa_output.platform-fe00b840.mailbox.stereo-fallback"); }
    QString selectedOutput() const { return bt.outputMode() == "aux" ? QStringLiteral("aux") : bt.audioSelection(true); }
    QString roleSelection(bool speaker) const { return speaker && bt.outputMode() == "aux" ? QString{} : bt.audioSelection(speaker); }
    qint64 routeVerifiedAt = -1;
    void loseRoute(const QString &reason) {
        routeVerifiedAt = -1;
        invalidateVolume();
        routeStatus = reason;
        reconcile();
    }
    bool ready() const {
        const auto p = pairing.snapshot();
        return bt.radio.ready() && !bluezOwner.isEmpty() && bt.inventoryAvailable() &&
               p.value("available").toBool() && !p.value("active").toBool();
    }
    static QString addressKey(QString address) { return address.replace(':','_'); }
    bool hasProfile(const QString &address, bool speaker) const {
        const QString profile = profiles.value("bluez_card." + addressKey(address)).toLower();
        return speaker ? profile.startsWith("a2dp-sink") :
               (profile.startsWith("audio-gateway") || profile.startsWith("a2dp-source"));
    }
    static QString uuid(bool speaker) {
        return speaker ? QStringLiteral("0000110b-0000-1000-8000-00805f9b34fb") :
                         QStringLiteral("0000110a-0000-1000-8000-00805f9b34fb");
    }
    void run(Phase next, const QStringList &args) {
        phase = next;
        process.start(QStringLiteral("pactl"), args);
        deadline.start(4000);
    }
    void tick() {
        if (phase != Idle || process.state() != QProcess::NotRunning) return;
        if (!ready()) {
            input.status = output.status = "Waiting for Bluetooth agent / pairing window to close";
            routeVerifiedAt = -1;
            invalidateVolume();
            routeStatus = "Waiting for Bluetooth";
            return;
        }
        run(Cards, {"--format=json", "list", "cards"});
    }
    bool routeStillSelected() const {
        if (bt.outputMode() == "aux") return ready() && routeAddress == "aux";
        return ready() && !routeAddress.isEmpty() && routeAddress == bt.audioSelection(true) &&
               !bt.approvedAudioPath(true).isEmpty();
    }
    void finished(bool ok) {
        deadline.stop();
        const auto data = process.readAllStandardOutput();
        process.readAllStandardError();
        const Phase completed = phase;
        phase = Idle;
        if (completed == Cards) {
            const auto doc = QJsonDocument::fromJson(data);
            cardsValid = ok && doc.isArray();
            profiles.clear();
            if (cardsValid) {
                for (const auto &entry : doc.array()) {
                    const auto card = entry.toObject();
                    const auto active = card.value("active_profile");
                    profiles.insert(card.value("name").toString(), active.isObject() ?
                        active.toObject().value("name").toString() : active.toString());
                }
            }
            if (!ready()) { routeVerifiedAt = -1; invalidateVolume(); return; }
            if (!cardsValid) { loseRoute("Audio service unavailable; retrying"); return; }
            const auto selectedSpeaker = selectedOutput();
            if (routeAddress != selectedSpeaker) { routeVerifiedAt = -1; invalidateVolume(); routeSink.clear(); }
            routeAddress = selectedSpeaker;
            if (!routeStillSelected() || (bt.outputMode() != "aux" && !hasProfile(routeAddress, true))) {
                loseRoute("Speaker unavailable; select phone audio if needed");
                return;
            }
            run(Sinks, {"--format=json", "list", "sinks"});
        } else if (completed == Sinks || completed == VerifyVolume) {
            const auto doc = QJsonDocument::fromJson(data);
            if (!ok || !routeStillSelected() || !doc.isArray()) { loseRoute("Speaker output unavailable; retrying"); return; }
            const QString prefix = "bluez_output." + addressKey(routeAddress) + ".";
            QJsonObject match;
            int matches = 0;
            for (const auto &entry : doc.array()) {
                const auto sink = entry.toObject();
                const QString name = sink.value("name").toString();
                if (bt.outputMode() == "aux" ? name == auxSink() : name.startsWith(prefix, Qt::CaseInsensitive)) {
                    match = sink; ++matches;
                }
            }
            if (matches != 1) { loseRoute("Waiting for unique speaker output"); return; }

            lastSinkState = match.value("state").toString().toUpper();
            lastSinkPoll.restart();
            routeSink = match.value("name").toString();
            routeSinkIndex = match.value("index").toInt(-1);
            if (volumeSink != routeSink) { routeVerifiedAt = -1; invalidateVolume(); }
            volumeSink = routeSink;
            volumeValid = readVolume(match);
            if (!volumeValid) {
                invalidateVolume();
                if (completed == Sinks) run(DefaultSink, {"get-default-sink"});
                return;
            }
            if (completed == VerifyVolume) {
                // Keep the actual readback, even if the requested change failed.
                volumeStatus = volumeStatus.startsWith("Audio control failed") ?
                    QStringLiteral("Audio control failed; volume refreshed") :
                    QStringLiteral("Speaker volume available");
                return;
            }
            if (pendingKind == None) volumeStatus = "Speaker volume available";
            run(DefaultSink, {"get-default-sink"});
        } else if (completed == DefaultSink || completed == VerifyDefault) {
            if (!ok || !routeStillSelected()) { loseRoute("Speaker routing unavailable; retrying"); return; }
            if (QString::fromUtf8(data).trimmed() == routeSink) {
                routeVerifiedAt = clock.elapsed();
                routeStatus = bt.outputMode() == "aux" ? "AUX selected; cable detection unavailable" : "Bluetooth speaker is default audio output";
                reconcile();
                if (pendingKind != None) applyPending();
                else run(Streams, {"--format=json", "list", "sink-inputs"});
            } else {
                routeVerifiedAt = -1;
                if (completed == VerifyDefault) loseRoute("Speaker routing failed; retrying");
                else run(SetDefault, {"set-default-sink", routeSink});
            }
        } else if (completed == SetDefault) {
            if (routeStillSelected()) routeStatus = ok ? "Speaker selected; verifying output" : "Speaker routing failed; retrying";
            if (!ok || !routeStillSelected()) loseRoute("Speaker routing failed; retrying");
            else run(VerifyDefault, {"get-default-sink"});
        } else if (completed == Streams) {
            streamsToMove.clear();
            const auto doc = QJsonDocument::fromJson(data);
            if (!ok || !routeStillSelected() || !doc.isArray()) return;
            QString phoneName;
            int phoneMatches = 0;
            for (const auto &device : bt.snapshot().value("devices").toArray()) {
                const auto phone = device.toObject();
                if (phone.value("address").toString() == bt.audioSelection(false)) {
                    phoneName = phone.value("name").toString();
                    ++phoneMatches;
                }
            }
            if (phoneMatches != 1) return;
            // Move only the approved phone's audio, leaving other applications alone.
            for (const auto &entry : doc.array()) {
                const auto stream = entry.toObject();
                const auto props = stream.value("properties").toObject();
                if (routeSinkIndex >= 0 && stream.value("sink").toInt(-1) != routeSinkIndex &&
                    isApprovedPhoneStream(props, bt.audioSelection(false), phoneName))
                    streamsToMove.append(QString::number(stream.value("index").toInt()));
            }
            moveNextStream();
        } else if (completed == MoveStream) {
            if (!ok) { routeStatus = "Audio stream move failed; retrying"; streamsToMove.clear(); }
            else moveNextStream();
        } else if (completed == ChangeVolume || completed == ChangeMute) {
            // Do not report a disconnect just because a command completed.
            // Keep the last confirmed value until immediate, real sink readback.
            volumeStatus = ok ? "Verifying speaker volume" : "Audio control failed; refreshing";
            if (!ok) qWarning() << "[AutoAudio] Speaker volume/mute request failed";
            if (!routeStillSelected() || volumeSink != routeSink) { invalidateVolume(); return; }
            run(VerifyVolume, {"--format=json", "list", "sinks"});
        }
    }
    void moveNextStream() {
        if (!routeStillSelected()) { streamsToMove.clear(); return; }
        if (!streamsToMove.isEmpty())
            run(MoveStream, {"move-sink-input", streamsToMove.takeFirst(), routeSink});
    }
    void reconcile() {
        if (!ready()) return;
        // If the selected output cannot be verified, never initiate input audio.
        // Release the phone profile before trying to recover the speaker.
        if (!speakerReady()) {
            input.status = "Speaker unavailable; use phone audio";
            if (dbusBusy) return;
            if (!cardsValid) return;
            if (releaseInput()) return;
            if (cardsValid) step(output, true);
            return;
        }
        if (dbusBusy || !cardsValid) return;
        // One D-Bus profile operation at a time, alternate priority on each attempt.
        if (preferOutput) { if (step(output, true)) { preferOutput = false; return; } if (step(input, false)) preferOutput = true; }
        else { if (step(input, false)) { preferOutput = true; return; } if (step(output, true)) preferOutput = false; }
    }
    bool releaseInput() {
        // Check the previous selection first, then the currently approved phone.
        // If PipeWire inventory failed, treat the audio connection as unknown.
        const auto selected = bt.audioSelection(false);
        for (const auto &address : QStringList{input.address, selected}) {
            if (address.isEmpty() || (cardsValid && !hasProfile(address, false))) continue;
            const auto path = bt.resolveAudioPath(address, false);
            if (path.isEmpty()) continue;
            if (clock.elapsed() < input.releaseRetryAt) return false;
            input.address = address;
            invoke(input, false, path, false);
            return true;
        }
        return false;
    }
    bool step(Role &role, bool speaker) {
        const auto selected = roleSelection(speaker);
        if (role.address != selected) {
            const auto old = bt.resolveAudioPath(role.address, speaker);
            if (!role.address.isEmpty() && !old.isEmpty()) {
                if (clock.elapsed() < role.retryAt) { role.status = "Waiting to switch previous audio profile"; return false; }
                invoke(role, speaker, old, false);
                return true;
            }
            // A removed/unavailable old device must not be addressed through a stale path.
            role.address = selected;
            role.retryAt = 0;
        }
        if (selected.isEmpty()) { role.status = "No device selected"; return false; }
        const auto path = bt.approvedAudioPath(speaker);
        if (path.isEmpty()) { role.status = "Saved device unavailable"; return false; }
        if (hasProfile(selected, speaker)) { role.status = "Audio profile ready"; role.retryAt = 0; return false; }
        if (clock.elapsed() < role.retryAt) { role.status = "Waiting to retry audio profile"; return false; }
        invoke(role, speaker, path, true);
        return true;
    }
    void invoke(Role &role, bool speaker, const QString &path, bool connecting) {
        if (!ready()) return;
        dbusBusy = true;
        role.status = connecting ? "Connecting audio profile..." : "Disconnecting previous audio profile...";
        const auto method = connecting ? QStringLiteral("ConnectProfile") : QStringLiteral("DisconnectProfile");
        auto message = QDBusMessage::createMethodCall(bluezOwner, path, "org.bluez.Device1", method);
        message << uuid(speaker);
        auto *watch = new QDBusPendingCallWatcher(bus.asyncCall(message, 30000), this);
        Role *target = &role;
        connect(watch, &QDBusPendingCallWatcher::finished, this,
            [this,target,connecting,speaker,method](QDBusPendingCallWatcher *call){
                QDBusPendingReply<> reply = *call;
                call->deleteLater();
                dbusBusy = false;
                const QString error = reply.isError() ? reply.error().name() : QString{};
                const bool ok = !reply.isError() ||
                    (connecting && error == "org.bluez.Error.AlreadyConnected") ||
                    (!connecting && error == "org.bluez.Error.NotConnected");
                if (ok && !connecting) {
                    target->address = roleSelection(speaker);
                    target->retryAt = 0;
                }
                else target->retryAt = clock.elapsed() + (ok ? 5000 : 15000);
                if (!connecting && !speaker) target->releaseRetryAt = clock.elapsed() + (ok ? 3000 : 10000);
                target->status = ok ? "Profile request accepted; checking audio" : "Profile request failed; will retry";
                qInfo() << "[AutoAudio]" << method << (speaker ? "speaker" : "music phone") << (ok ? QStringLiteral("accepted") : error);
            });
    }
};
