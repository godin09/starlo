#pragma once

#include <QByteArray>
#include <QHash>
#include <QMap>
#include <QString>
#include <QElapsedTimer>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtEndian>
#include <QDebug>
#include <functional>
#include "ble_json_schema.h"

class BlePacketCodec
{
    struct Assembly {
        quint16 count = 0;
        qsizetype size = 0;
        QMap<quint16, QByteArray> fragments;
        QElapsedTimer age;
    };

    QHash<QString, Assembly> pending;

public:
    void receive(const QString &peer,
                 quint8 expectedType,
                 const QByteArray &packet,
                 const std::function<void(quint8, const QJsonObject &)> &onMessage = {})
    {
        // Remove expired incomplete messages.
        for (auto it = pending.begin();
             it != pending.end();) {
            if (it.value().age.elapsed() >= 60000)
                it = pending.erase(it);
            else
                ++it;
        }

        if (peer.isEmpty() ||
            packet.size() < 12 ||
            packet.size() > 512) {
            qWarning() << "[BLE] Invalid packet size or peer";
            return;
        }

        const char *p = packet.constData();

        const quint8 version = quint8(p[0]);
        const quint8 type = quint8(p[1]);

        const quint32 id =
            qFromLittleEndian<quint32>(p + 2);

        const quint16 index =
            qFromLittleEndian<quint16>(p + 6);

        const quint16 count =
            qFromLittleEndian<quint16>(p + 8);

        const quint16 length =
            qFromLittleEndian<quint16>(p + 10);

        if (version != 1 ||
            type != expectedType ||
            count == 0 ||
            count > 8192 ||
            index >= count ||
            length == 0 ||
            length != packet.size() - 12) {

            qWarning() << "[BLE] Invalid packet header";
            return;
        }

        const QString key =
            peer + ":" + QString::number(type)
                 + ":" + QString::number(id);

        if (!pending.contains(key)) {
            if (pending.size() >= 8) {
                qWarning() << "[BLE] Assembly limit reached";
                return;
            }

            Assembly assembly;
            assembly.count = count;
            assembly.age.start();

            pending.insert(key, assembly);
        }

        auto &assembly = pending[key];

        if (assembly.count != count) {
            pending.remove(key);
            return;
        }

        const QByteArray payload = packet.mid(12);

        if (assembly.fragments.contains(index)) {
            if (assembly.fragments.value(index) != payload)
                pending.remove(key);

            return;
        }

        if (assembly.size + payload.size() > 65536) {
            pending.remove(key);
            qWarning() << "[BLE] Message too large";
            return;
        }

        assembly.fragments.insert(index, payload);
        assembly.size += payload.size();

        if (!onMessage)
            qInfo() << "[BLE] Fragment"
                    << index + 1 << "/" << count
                    << "Message ID:" << id;

        if (assembly.fragments.size() != count)
            return;

        QByteArray complete;
        complete.reserve(assembly.size);

        for (quint16 i = 0; i < count; ++i)
            complete.append(assembly.fragments.value(i));

        pending.remove(key);

        QJsonParseError error;

        const auto document =
            QJsonDocument::fromJson(complete, &error);

        if (error.error != QJsonParseError::NoError ||
            !document.isObject()) {
            qWarning() << "[BLE] Invalid JSON";
            return;
        }

        qInfo() << "[BLE] Complete JSON received"
                << "Type:" << type
                << "ID:" << id
                << "Bytes:" << complete.size();

        if (onMessage) {
            onMessage(type, document.object());
            return;
        }

        if (document.object().value("test").toBool())
            qInfo() << "[BLE] Reassembly test passed";
        else if (type == 1 || type == 2 || type == 3) {
            QString reason;

            if (!BleJsonSchema::validate(
                    type, document.object(), reason)) {
                qWarning() << "[BLE] Rejected JSON:" << reason;
                return;
            }

            qInfo() << "[BLE] Navigation schema validated:" << type;
        }
    }
};
