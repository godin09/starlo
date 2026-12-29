#pragma once
#include "cockpit_sync.h"

#include <QElapsedTimer>
#include <QString>
#include <QSet>
#include <QTemporaryDir>
#include <QJsonObject>
#include <QJsonArray>
#include <QJsonDocument>
#include <QtGlobal>
#include "ble_navigation_state.h"
#include "bluetooth_manager.h"
#include "speaker_pair_trace.h"

class QCoreApplication;

struct BleGatewayState {
    CockpitSync sync;
    QByteArray destinationCommand;
    QByteArray voiceCommand;
    QElapsedTimer voiceAge;
    QJsonObject voiceView;
    bool voiceMuted = false;
    QJsonObject destinationView;
    QElapsedTimer destinationAge, destinationPoll;
    QByteArray pollPhone() {
        destinationPoll.start();
        if (!voiceCommand.isEmpty() && voiceAge.isValid() && voiceAge.elapsed() < 10000)
            return voiceCommand;
        if (destinationAge.isValid() && destinationAge.elapsed() < 60000)
            return destinationCommand;
        return {};
    }
    void phoneReply(const QByteArray &value) {
        const auto reply = QJsonDocument::fromJson(value).object();
        if (value.size() <= 512 && !voiceCommand.isEmpty()
            && voiceAge.isValid() && voiceAge.elapsed() < 10000
            && reply.value("id") == voiceView.value("id")) {
            voiceView["status"] = reply.value("status").toString().left(100);
            voiceView["busy"] = false;
            voiceCommand.clear();
            return;
        }
        if (value.size() <= 512) {
            if (!sync.active() && reply.contains("voiceMuted")) {
                voiceMuted = reply.value("voiceMuted").toBool();
            }
            if (!destinationCommand.isEmpty()
                && destinationAge.isValid() && destinationAge.elapsed() < 60000
                && reply.value("id") == destinationView.value("id")) {
                destinationView["status"] = reply.value("status").toString().left(100);
                auto rows = reply.value("rows").toArray();
                QJsonArray clean;
                for (const auto &row : rows) {
                    if (clean.size() < 5 && row.isString()) clean.append(row.toString().left(100));
                }
                destinationView["rows"] = clean;
                destinationView["busy"] = false;
                destinationCommand.clear();
            } else if (!destinationCommand.isEmpty()
                && reply.value("op").toString() == "voice") {
                destinationCommand.clear();
            }
        }
    }
    QString peerPath;
    QString bluezOwner;
    bool registered = false;
    bool advertising = false;
    bool connected = false;
    quint64 epoch = 0;
    BleNavigationState navigation;
    bool transportProbe = false;
    BluetoothManager bluetooth;
    SpeakerPairTrace speakerTrace;
    // Snapshot is rebuilt from BlueZ inventory, never from a guessed phone path.
    QString mediaDevice, mediaTarget, mediaInterface;
    QJsonObject mediaTrack;
    QTemporaryDir artworkDir;
    QString artworkPeer, artworkTitle, artworkFile;
    int artworkDuration = 0;
    bool mediaBusy = false;
    QString mediaCommandStatus;

    void setPeer(const QString &peer) {
        if (peer == peerPath && connected == !peer.isEmpty()) return;
        ++epoch; sync.reset(); voiceMuted=false; voiceCommand.clear(); voiceView={};
        destinationCommand.clear(); destinationView = {}; destinationAge.invalidate(); destinationPoll.invalidate();
        navigation.clear();
        peerPath = peer;
        connected = !peer.isEmpty();
    }
};

void startBleGateway(QCoreApplication &app, BleGatewayState &state);
