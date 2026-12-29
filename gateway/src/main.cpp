#include <QProcess>
#include <QUuid>
#include <QFileInfo>
#include <QJsonArray>
#include <QFile>
#include <QJsonDocument>
#include <QUrl>
#include <QCoreApplication>
#include <QWebSocketServer>
#include <QWebSocket>
#include <QWebSocketCorsAuthenticator>
#include <QHostAddress>
#include <QDateTime>
#include <QJsonObject>
#include <QJsonDocument>
#include <QTimer>
#include <QSet>
#include <QHash>
#include <QDebug>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusObjectPath>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include "serial_telemetry.h"
#include "ble_sensor_telemetry.h"
#include "ble_gateway.h"
#include "classic_sync.h"
#include "pairing_agent.h"
#include "audio_connection_manager.h"
#include "telephony_manager.h"

int main(int argc, char *argv[])
{
    QCoreApplication app(argc, argv);

    app.setApplicationName("VisteonBackend");

    QSet<QWebSocket *> clients;
    QHash<QWebSocket *, QJsonObject> lastRoutes;
    SerialTelemetry serial;
    BleSensorTelemetry sensorBle;
    BleGatewayState ble;

    QWebSocketServer server(
        QStringLiteral("Visteon Backend"),
        QWebSocketServer::NonSecureMode
    );

    // Native local UI only: reject browser-origin WebSocket handshakes.
    QObject::connect(&server, &QWebSocketServer::originAuthenticationRequired,
        &app, [](QWebSocketCorsAuthenticator *auth) {
            auth->setAllowed(auth->origin().isEmpty());
        });
    if (!server.listen(QHostAddress::LocalHost, 8765)) {
        qCritical() << "[Backend] Cannot start server:"
                    << server.errorString();
        return 1;
    }

    qInfo() << "[Backend] Native C++ gateway started";
    qInfo() << "[Backend] Listening on ws://127.0.0.1:8765";

    if (qEnvironmentVariableIntValue("VISTEON_DISABLE_SENSOR_BLE") == 1)
        qInfo() << "[BLE Sensor] Disabled for audio isolation test";
    else
        sensorBle.start();
    startBleGateway(app, ble);
    ClassicSync classic(ble);
    PairingAgent pairing(ble.bluezOwner, ble.speakerTrace);

    pairing.setSpeakerVerification([&ble](const QString &path) {
        return ble.bluetooth.confirmedSpeaker(path);
    });
    QObject::connect(&app, &QCoreApplication::aboutToQuit, &pairing, [&]{ pairing.stop(); });

    AudioConnectionManager audio(ble.bluetooth, pairing, ble.bluezOwner);
    TelephonyManager telephony(ble.bluetooth, &app);
    auto phoneBusy=[&telephony](){
        auto t=telephony.snapshot();
        return t["has_active_call"].toBool() || t["dial_pending"].toBool();
    };
    pairing.activatePhone=[&](const QString &path){
        if(phoneBusy() || !ble.bluetooth.useConfirmedPhone(path))return false;
        ble.setPeer(ble.bluetooth.peer());
        return true;
    };
    // Only remove live links for identifiable, non-selected bonded phones.
    // The old bond remains stored. No sensor, audio sink or unknown peripheral is targeted.
    QTimer singlePhone;
    QObject::connect(&singlePhone,&QTimer::timeout,&app,[&]{
        if(pairing.busy() || phoneBusy() || ble.bluezOwner.isEmpty() || !ble.bluetooth.radio.ready())return;
        for(const auto &path:ble.bluetooth.otherPhones()){
            if(!path.startsWith("/org/bluez/hci0/dev_"))continue;
            auto msg=QDBusMessage::createMethodCall(ble.bluezOwner,path,"org.bluez.Device1","Disconnect");
            QDBusConnection::systemBus().asyncCall(msg,2500);
        }
    });
    singlePhone.start(3000);
    pairing.setAudioPolicy([&ble, &audio](const QString &path, const QString &uuid) {
        if(uuid.toLower()=="6f8d7121-c8a6-4b41-a44a-aa164e50e214") return ble.bluetooth.currentPhone(path);
        if (ble.bluetooth.outputMode() == "aux" && path == ble.bluetooth.approvedAudioPath(true)) return false;
        if (ble.bluetooth.authorizeTelephony(path, uuid)) return true;
        if (!ble.bluetooth.authorizeAudio(path, uuid)) return false;
        if (path == ble.bluetooth.approvedAudioPath(false)) return audio.speakerReady();
        return true;
    });

    auto mediaCommand=[&](QString method,QString address) -> int {
        if (method!="Play" && method!="Pause" && method!="Next" && method!="Previous") return CockpitSync::Rejected;
        if (ble.mediaBusy) return CockpitSync::Busy;
        if (address!=ble.bluetooth.audioSelection(false) || !audio.musicReady() || ble.mediaTarget.isEmpty()
            || ble.mediaDevice!=ble.bluetooth.approvedAudioPath(false) || ble.bluezOwner.isEmpty()) return CockpitSync::Rejected;
        const auto target = ble.mediaTarget;
        const auto device = ble.mediaDevice;
        const auto request = QDBusMessage::createMethodCall(ble.bluezOwner, target, ble.mediaInterface, method);
        ble.mediaBusy = true;
        ble.mediaCommandStatus = "Sending playback command...";
        auto *watch = new QDBusPendingCallWatcher(QDBusConnection::systemBus().asyncCall(request, 4000), &app);
        QObject::connect(watch, &QDBusPendingCallWatcher::finished, &app,
            [&ble, target, device, method](QDBusPendingCallWatcher *call) {
                QDBusPendingReply<> reply = *call;
                call->deleteLater();
                ble.mediaBusy = false;
                if (ble.mediaDevice != device || ble.mediaTarget != target ||
                    ble.bluetooth.approvedAudioPath(false) != device) return;
                ble.mediaCommandStatus = reply.isError() ? QStringLiteral("Phone did not accept playback command") : QString{};
                qInfo() << "[Media]" << method << (reply.isError() ? reply.error().name() : QStringLiteral("accepted"));
            });
        return CockpitSync::Accepted;
    };
    ble.sync.apply=[&](int op,int value) -> int {
        using S=CockpitSync;
        if (op==S::Volume || op==S::Mute) {
            const auto a=audio.volumeSnapshot();
            if (!a.value("available").toBool()) return S::Rejected;
            if (a.value("busy").toBool()) return S::Busy;
            if (op==S::Volume) audio.requestVolume(value); else audio.requestMute(value!=0);
        } else if (op==S::Output) {
            const auto t=telephony.snapshot();
            if (t.value("has_active_call").toBool() || t.value("dial_pending").toBool()) return S::Rejected;
            if (!ble.bluetooth.setOutputMode(value?"bluetooth":"aux")) return S::Rejected;
        } else if (op==S::Play || op==S::Next || op==S::Previous) {
            if (ble.peerPath!=ble.mediaDevice) return S::Rejected;
            return mediaCommand(op==S::Next?"Next":op==S::Previous?"Previous":value?"Play":"Pause",
                                ble.bluetooth.audioSelection(false));
        } else return S::Rejected;
        return S::Accepted;
    };
    auto telemetry = [&serial, &sensorBle, &ble, &pairing, &audio, &telephony, &classic]() -> QJsonObject {
        sensorBle.setPlaying(audio.deferDiscovery());
        QJsonObject data = sensorBle.snapshot();
        data["serial_connected"] = serial.connected();
        if (data["sensor_valid"].toBool()) {
            data["sensor_source"] = "ble";
        } else if (serial.valid()) {
            data["sensor_source"] = "serial";
            data["sensor_valid"] = true;
            data["fuel"] = serial.fuel();
            data["fuel_raw"] = serial.rawFuel();
            data["battery"] = serial.battery();
        } else {
            data["sensor_source"] = data.contains("fuel") || data.contains("battery_percent") || data.contains("temperature_c") ? "ble-partial" : "none";
        }
        data["cockpit_sync"]=1;
        data["clock"] = QDateTime::currentDateTime().toString("HH:mm:ss");

        auto bleData = ble.navigation.snapshot(ble.connected);
        bleData["connected"] = ble.connected;
        bleData["registered"] = ble.registered;
        bleData["advertising"] = ble.advertising;
        if (!ble.destinationCommand.isEmpty() && ble.destinationAge.elapsed() >= 60000) {
            ble.destinationCommand.clear();
            ble.destinationView["busy"] = false;
            ble.destinationView["status"] = "Phone timed out. Search again.";
        }
        auto destination = ble.destinationView;
        destination["available"] = ble.connected && ble.destinationPoll.isValid()
                                   && ble.destinationPoll.elapsed() < 10000;
        ble.sync.expire();
        if (ble.sync.active()) ble.voiceMuted=ble.sync.confirmed;
        destination["voiceMuted"] = ble.sync.voicePending ? ble.sync.desired : ble.voiceMuted;
        destination["syncReady"] = ble.sync.active();
        destination["compareCode"] = 0;
        data["destination"] = destination;
        if (!ble.voiceCommand.isEmpty() && ble.voiceAge.elapsed() >= 10000) {
            ble.voiceCommand.clear();
            ble.voiceView["busy"] = false;
            ble.voiceView["status"] = "Phone timed out.";
        }
        auto voice = ble.voiceView;
        voice["available"] = QFileInfo::exists("/opt/visteon/bin/visteon-local-voice.sh")
                             || (ble.connected && ble.destinationPoll.isValid()
                                 && ble.destinationPoll.elapsed() < 10000);
        data["voice"] = voice;
        data["ble"] = bleData;

        auto bluetooth = ble.bluetooth.snapshot();
        bluetooth["single_phone"] = true;
        bluetooth["classic_ready"] = classic.registered;
        bluetooth["classic_link"] = classic.linked();
        bluetooth["classic_navigation"] = true;
        bluetooth["classic_search_supported"] = true;
        bluetooth["classic_search"] = classic.searchLive();
        bluetooth["nav_received"] = classic.acceptedMask;
        bluetooth["nav_rejected"] = double(classic.rejects);
        bluetooth["pairing"] = pairing.snapshot();
        if (pairing.snapshot().value("phone_scanning").toBool())
            bluetooth["phone_candidates"] = ble.bluetooth.phoneCandidates();
        if (pairing.snapshot().value("scanning").toBool())
            bluetooth["speaker_candidates"] = ble.bluetooth.speakerCandidates();
        bluetooth["music_connection"] = audio.musicStatus();
        bluetooth["speaker_connection"] = audio.speakerStatus();
        bluetooth["routing_status"] = audio.routingStatus();
        bluetooth["volume"] = audio.volumeSnapshot();
        const bool mediaAvailable = audio.musicReady() && !ble.mediaTarget.isEmpty() &&
            ble.mediaDevice == ble.bluetooth.approvedAudioPath(false);
        QJsonObject media = mediaAvailable ? ble.mediaTrack : QJsonObject{};
        if (mediaAvailable && !media.contains("artwork_url")) {
            QFile artMeta(qEnvironmentVariable("XDG_RUNTIME_DIR", "/run/user/1000") + "/visteon-avrcp-art/current.json");
            if (artMeta.open(QIODevice::ReadOnly)) {
                const auto doc = QJsonDocument::fromJson(artMeta.readAll()).object();
                const auto f = doc.value("file").toString();
                if (doc.value("device").toString() == ble.mediaDevice &&
                    doc.value("title").toString().left(512).trimmed() == media.value("title").toString().trimmed() &&
                    !f.isEmpty() && QFile::exists(f))
                    media["artwork_url"] = QUrl::fromLocalFile(f).toString();
            }
        }
        media["available"] = mediaAvailable;
        media["busy"] = mediaAvailable && ble.mediaBusy;
        media["command_status"] = mediaAvailable ? ble.mediaCommandStatus : QString{};
        media["address"] = mediaAvailable ? ble.bluetooth.audioSelection(false) : QString{};
        bluetooth["media"] = media;
        data["bluetooth"] = bluetooth;
        auto tel = telephony.snapshot();
     {
         static qint64 pbMtime = -1;
         static QJsonObject pbCache;
         const QString pbPath = qEnvironmentVariable("XDG_RUNTIME_DIR", "/run/user/1000") + "/visteon-pbap/phonebook.json";
         QFileInfo pbInfo(pbPath);
         if (!pbInfo.exists()) {
             pbMtime = -1;
             pbCache = QJsonObject{};
         } else {
             const qint64 mt = pbInfo.lastModified().toMSecsSinceEpoch();
             if (mt != pbMtime) {
                 QFile f(pbPath);
                 if (f.open(QIODevice::ReadOnly)) {
                     pbCache = QJsonDocument::fromJson(f.readAll()).object();
                     pbMtime = mt;
                 }
             }
         }
         auto normPhone = [](const QString &s) {
             QString d;
             for (const QChar c : s) if (c.isDigit()) d.append(c);
             return d.size() >= 10 ? d.right(10) : d;
         };
         const auto mac = pbCache.value("mac").toString().toUpper();
         const bool matchingBook = !mac.isEmpty() && !tel.value("dial_target").toString().isEmpty()
             && mac == ble.bluetooth.audioSelection(false);
         const auto book = matchingBook ? pbCache : QJsonObject{};
         const auto contacts = book.value("contacts").toObject();
         if (tel.value("has_active_call").toBool() && !contacts.isEmpty()) {
             auto ac = tel.value("active_call").toObject();
             const auto num = ac.value("number").toString();
             const auto cur = ac.value("name").toString().trimmed();
             if (cur.isEmpty() || cur == num) {
                 const auto resolved = contacts.value(normPhone(num)).toString();
                 if (!resolved.isEmpty()) {
                     ac["name"] = resolved;
                     tel["active_call"] = ac;
                 }
             }
         }
         QJsonArray merged;
         for (const auto &v : tel.value("recent_calls").toArray()) {
             auto obj = v.toObject();
             if (obj.value("name").toString().trimmed().isEmpty() && !contacts.isEmpty()) {
                 const auto resolved = contacts.value(normPhone(obj.value("number").toString())).toString();
                 if (!resolved.isEmpty()) obj["name"] = resolved;
             }
             merged.append(obj);
         }
         for (const auto &v : book.value("recent_calls").toArray()) {
             if (merged.size() >= 20) break;
             const auto s = v.toObject();
             const auto dir = s.value("direction").toString("incoming");
             merged.append(QJsonObject{
                 {"number", s.value("number").toString("Unknown")},
                 {"name", s.value("name").toString()},
                 {"direction", dir},
                 {"outcome", dir},
                 {"duration_s", 0},
                 {"timestamp_ms", s.value("timestamp_ms").toDouble(0)}
             });
         }
         tel["recent_calls"] = merged;
     }
     data["telephony"] = tel;

        data["timestamp_ms"] =
            QDateTime::currentMSecsSinceEpoch();

        return data;
    };

    auto sendSnapshot = [&](QWebSocket *client, const QJsonObject &snapshot) {
        QJsonObject message = snapshot;
        const auto route = ble.navigation.routeForSnapshot(snapshot.value("ble").toObject());
        // Empty object is an explicit clear. Omission means unchanged.
        // Each new client gets a full snapshot, including current geometry.
        const bool changed = !lastRoutes.contains(client) || lastRoutes.value(client) != route;
        if (changed)
            message.insert("route_update", route);
        const auto bytes = QJsonDocument(message).toJson(QJsonDocument::Compact);
        if (client->sendTextMessage(QString::fromUtf8(bytes)) >= 0 && changed)
            lastRoutes.insert(client, route);
    };

    QObject::connect(
        &server,
        &QWebSocketServer::newConnection,
        &app,
        [&]() {
            while (server.hasPendingConnections()) {

                QWebSocket *client =
                    server.nextPendingConnection();

                if (!client)
                    continue;

                client->setParent(&server);
                clients.insert(client);

                qInfo() << "[Backend] Cluster connected";

                sendSnapshot(client, telemetry());

                // Only this narrowly scoped local bench command is enabled.
                QObject::connect(client, &QWebSocket::textMessageReceived, &server,
                    [&ble, &pairing, &audio, &telephony, &app, &mediaCommand, &phoneBusy](const QString &message) {
                        if (message.size() > 1024) return;
                        const auto doc = QJsonDocument::fromJson(message.toUtf8());
                        if (!doc.isObject()) return;
                        const auto cmd = doc.object();
                        const QString action = cmd.value("action").toString();
                        if (action == "DIAL_NUMBER") { telephony.dial(cmd.value("number").toString(), cmd.value("target").toString()); return; }
                        if (action == "SET_VOICE_MUTED") {
                            const bool muted = cmd.value("muted").toBool();
                            if (ble.sync.active()) { ble.sync.request(muted); return; }
                            ble.voiceMuted = muted;
                            if (ble.destinationPoll.isValid() && ble.destinationPoll.elapsed() < 10000
                                && ble.destinationCommand.isEmpty()) {
                                const QString id = QUuid::createUuid().toString(QUuid::Id128);
                                QJsonObject request{{"id", id}, {"op", "voice"}, {"muted", muted}};
                                ble.destinationCommand = QJsonDocument(request).toJson(QJsonDocument::Compact);
                                ble.destinationAge.start();
                            }
                            return;
                        }
                        if (action == "END_GUIDANCE") { ble.sync.request(false,true); return; }
                        if (action == "VOICE_LISTEN") {
                            if (ble.voiceView.value("busy").toBool()) return;
                            const QString id = QUuid::createUuid().toString(QUuid::Id128);
                            if (QFileInfo::exists("/opt/visteon/bin/visteon-local-voice.sh")) {
                                ble.voiceCommand.clear();
                                ble.voiceView = QJsonObject{{"id", id}, {"busy", true}, {"status", "Listening..."}};
                                auto *proc = new QProcess(&app);
                                proc->setProcessChannelMode(QProcess::MergedChannels);
                                QObject::connect(proc, &QProcess::readyReadStandardOutput, &app, [&ble, proc]() {
                                    const auto lines = QString::fromUtf8(proc->readAllStandardOutput()).split('\n', Qt::SkipEmptyParts);
                                    for (const auto &raw : lines) {
                                        const QString line = raw.trimmed();
                                        if (line.startsWith("STATUS:")) {
                                            ble.voiceView["status"] = line.mid(7).trimmed().left(100);
                                        } else if (line.startsWith("RESULT:")) {
                                            ble.voiceView["status"] = line.mid(7).trimmed().left(100);
                                        }
                                    }
                                });
                                QObject::connect(proc, QOverload<int, QProcess::ExitStatus>::of(&QProcess::finished), &app, [&ble, proc](int code, QProcess::ExitStatus) {
                                    const auto lines = QString::fromUtf8(proc->readAllStandardOutput()).split('\n', Qt::SkipEmptyParts);
                                    for (const auto &raw : lines) {
                                        const QString line = raw.trimmed();
                                        if (line.startsWith("RESULT:")) {
                                            ble.voiceView["status"] = line.mid(7).trimmed().left(100);
                                        }
                                    }
                                    if (code != 0 && ble.voiceView.value("status").toString() == "Listening...") {
                                        ble.voiceView["status"] = "Voice command failed.";
                                    }
                                    ble.voiceView["busy"] = false;
                                    proc->deleteLater();
                                });
                                QObject::connect(proc, &QProcess::errorOccurred, &app, [&ble, proc](QProcess::ProcessError) {
                                    ble.voiceView["busy"] = false;
                                    ble.voiceView["status"] = "Mic script error.";
                                    proc->deleteLater();
                                });
                                proc->start("/opt/visteon/bin/visteon-local-voice.sh");
                                return;
                            }
                            if (!ble.connected || !ble.destinationPoll.isValid() || ble.destinationPoll.elapsed() >= 10000
                                || !ble.voiceCommand.isEmpty()) return;
                            const QJsonObject request{{"id", id}, {"op", "voice_listen"}};
                            ble.voiceCommand = QJsonDocument(request).toJson(QJsonDocument::Compact);
                            ble.voiceAge.start();
                            ble.voiceView = QJsonObject{{"id", id}, {"busy", true}, {"status", "Waking phone mic..."}};
                            return;
                        }
                        if (action == "DESTINATION") {
                            if (!ble.connected || !ble.destinationPoll.isValid() || ble.destinationPoll.elapsed() >= 10000
                                || !ble.destinationCommand.isEmpty()) return;
                            const QString id = QUuid::createUuid().toString(QUuid::Id128);
                            QJsonObject request{{"id",id}};
                            const auto query = cmd["query"].toString().trimmed();
                            if (!query.isEmpty() && query.toUtf8().size() <= 48) {
                                request["op"]="search"; request["q"]=query;
                            } else {
                                const int index=cmd["index"].toInt(-1);
                                if (index < 0 || index >= ble.destinationView["rows"].toArray().size()
                                    || cmd["search"] != ble.destinationView["id"]) return;
                                request["op"]="start"; request["search"]=cmd["search"]; request["index"]=index;
                            }
                            ble.destinationCommand=QJsonDocument(request).toJson(QJsonDocument::Compact);
                            ble.destinationAge.start();
                            ble.destinationView = QJsonObject{{"id",id},{"busy",true},{"status","Waiting for phoneÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬ÃƒÂ¢Ã¢â‚¬Å¾Ã‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€šÃ‚Â ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¾Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¾ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬ÃƒÂ¢Ã¢â‚¬Å¾Ã‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â¦ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã¢â‚¬Â¦Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬ÃƒÂ¢Ã¢â‚¬Å¾Ã‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€šÃ‚Â ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¾Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã¢â‚¬Â¦Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬ÃƒÂ¢Ã¢â‚¬Å¾Ã‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â¦ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¦ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬ÃƒÂ¢Ã¢â‚¬Å¾Ã‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â¦ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã¢â‚¬Â¦Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬ÃƒÂ¢Ã¢â‚¬Å¾Ã‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€šÃ‚Â ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¾Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã¢â‚¬Â¦Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€šÃ‚Â¦ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬ÃƒÂ¢Ã¢â‚¬Å¾Ã‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã‚Â¦ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã¢â‚¬Â ÃƒÂ¢Ã¢â€šÂ¬Ã¢â€žÂ¢ÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡Ãƒâ€šÃ‚Â¬ÃƒÆ’Ã¢â‚¬Â¦Ãƒâ€šÃ‚Â¡ÃƒÆ’Ã†â€™Ãƒâ€ Ã¢â‚¬â„¢ÃƒÆ’Ã‚Â¢ÃƒÂ¢Ã¢â‚¬Å¡Ã‚Â¬Ãƒâ€¦Ã‚Â¡ÃƒÆ’Ã†â€™ÃƒÂ¢Ã¢â€šÂ¬Ã…Â¡ÃƒÆ’Ã¢â‚¬Å¡Ãƒâ€šÃ‚Â¦"}};
                            return;
                        }
                        if (action == "ANSWER_CALL")
 { telephony.answerCall(); return; }
                        if (action == "REJECT_CALL") { telephony.rejectCall(); return; }
                        if (action == "HANGUP_CALL") { telephony.hangupCall(); return; }
                        if (action == "SET_CALL_AUDIO_MODE" && cmd.value("mode").isString()) {
                            telephony.setAudioMode(cmd.value("mode").toString());
                            return;
                        }
                        if (action == "FORGET_DEVICE" && cmd.value("address").isString()) {
                            const auto address = cmd.value("address").toString().toUpper();
                            const auto p = pairing.snapshot();
                            if (ble.bluezOwner.isEmpty() || p.value("active").toBool() ||
                                p.value("speaker_pairing").toBool()) return;
                            const auto candidate = ble.bluetooth.forgetPath(address);
                            if (!candidate.startsWith("/org/bluez/hci0/dev_")) return;
                            const auto path = ble.bluetooth.beginForget(address);
                            ble.setPeer(ble.bluetooth.peer());
                            if (path.isEmpty()) return;
                            const auto generation = ble.bluetooth.removalGeneration();
                            auto request = QDBusMessage::createMethodCall(ble.bluezOwner,
                                "/org/bluez/hci0", "org.bluez.Adapter1", "RemoveDevice");
                            request << QVariant::fromValue(QDBusObjectPath(path));
                            auto *watch = new QDBusPendingCallWatcher(
                                QDBusConnection::systemBus().asyncCall(request, 15000), &app);
                            QObject::connect(watch, &QDBusPendingCallWatcher::finished, &app,
                                [&ble, &app, address, generation](QDBusPendingCallWatcher *call) {
                                    QDBusPendingReply<> reply = *call;
                                    call->deleteLater();
                                    ble.bluetooth.finishForget(!reply.isError(), reply.isError() ? reply.error().name() : QString{});
                                    if (!reply.isError()) QTimer::singleShot(8000, &app, [&ble, address, generation] {
                                        if (ble.bluetooth.removalGeneration() == generation &&
                                            ble.bluetooth.forgettingAddress() == address)
                                            ble.bluetooth.finishForget(false, "Inventory did not confirm removal");
                                    });
                                });
                            return;
                        }
                        if (!ble.bluetooth.forgettingAddress().isEmpty() &&
                            (action == "BEGIN_PHONE_PAIRING" || action == "BEGIN_SPEAKER_SCAN" ||
                             action == "PAIR_SPEAKER")) return;
                        if (action == "MEDIA_CONTROL") {
                            mediaCommand(cmd.value("method").toString(),cmd.value("address").toString());
                            return;
                        }
                        if (action == "SET_SPEAKER_VOLUME") {
                            const auto v = cmd.value("percent");
                            if (v.isDouble() && v.toDouble() >= 0 && v.toDouble() <= 100 && v.toDouble() == v.toInt(-1))
                                audio.requestVolume(v.toInt());
                            return;
                        }
                        if (action == "SET_SPEAKER_MUTE") {
                            if (cmd.value("muted").isBool()) audio.requestMute(cmd.value("muted").toBool());
                            return;
                        }
                        if (action == "BEGIN_SPEAKER_SCAN") { pairing.beginSpeakerScan(); return; }
                        if (action == "PAIR_PHONE" && cmd.value("address").isString()) {
                            if (!ble.bluetooth.forgettingAddress().isEmpty()) return;
                            const QString address = cmd.value("address").toString().toUpper();
                            if (address.size() <= 17) {
                                const auto path = ble.bluetooth.phoneCandidatePath(address);
                                if (!path.isEmpty()) pairing.pairPhone(path);
                            }
                            return;
                        }
                        if (action == "PAIR_SPEAKER" && cmd.value("address").isString()) {
                            const QString address = cmd.value("address").toString().toUpper();
                            if (address.size() <= 17) {
                                const auto path = ble.bluetooth.speakerCandidatePath(address);
                                if (!path.isEmpty()) pairing.pairSpeaker(path);
                            }
                            return;
                        }
                        if (action == "BEGIN_PHONE_PAIRING") { if(!phoneBusy()) pairing.begin(); return; }
                        if (action == "CLOSE_PHONE_PAIRING") { pairing.stop(); return; }
                        if (action == "CONFIRM_PHONE_PAIRING" && cmd.value("token").isString() && cmd.value("accept").isBool()) {
                            pairing.decide(cmd.value("token").toString(), cmd.value("accept").toBool());
                            return;
                        }
                        if (action == "SET_AUDIO_OUTPUT" && cmd.value("mode").isString()) {
                            ble.bluetooth.setOutputMode(cmd.value("mode").toString());
                            return;
                        }
                        if ((action == "SELECT_MUSIC_PHONE" || action == "SELECT_AUDIO_SPEAKER") && cmd.value("address").isString()) {
                            const QString address = cmd.value("address").toString().toUpper();
                            if(action=="SELECT_AUDIO_SPEAKER"){
                                if(address.size()<=17)ble.bluetooth.selectAudio(address,true);
                            }else if(!phoneBusy() && !pairing.busy() && address.size()<=17 && ble.bluetooth.select(address)){
                                ble.setPeer(ble.bluetooth.peer());
                            }
                            return;
                        }
                        if (action != "SELECT_NAVIGATION_PHONE" ||
                            !cmd.value("address").isString()) return;
                        const QString address = cmd.value("address").toString().toUpper();
                        if (address.size() > 17 || phoneBusy() || pairing.busy() || !ble.bluetooth.select(address)) return;
                        ble.setPeer(ble.bluetooth.peer());
                        qInfo() << "[BLE] Authorized bonded phone link:" << ble.connected;
                    });

                QObject::connect(
                    client,
                    &QWebSocket::disconnected,
                    &server,
                    [&, client]() {
                        clients.remove(client);
                        if (clients.isEmpty()) pairing.stop("UI disconnected; pairing closed");
                        lastRoutes.remove(client);
                        client->deleteLater();

                        qInfo()
                            << "[Backend] Cluster disconnected";
                    });
            }
        });

    QTimer heartbeat;

    QObject::connect(
        &heartbeat,
        &QTimer::timeout,
        &app,
        [&]() {
            const QJsonObject snapshot = telemetry();
            ble.sync.current=snapshot;
            if (ble.mediaDevice!=ble.peerPath) {
                auto bt=snapshot.value("bluetooth").toObject();
                bt.remove("media");
                ble.sync.current["bluetooth"]=bt;
            }
            ble.sync.clock.start();

            for (QWebSocket *client : clients) {
                if (client->state() ==
                    QAbstractSocket::ConnectedState) {
                    sendSnapshot(client, snapshot);
                }
            }
        });

    heartbeat.start(50);

    qInfo() << "[Backend] Waiting for hardware integration";

    return app.exec();
}
