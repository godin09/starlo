#pragma once

#include <QByteArray>
#include <QList>
#include <QtEndian>
#include <QtGlobal>

inline QList<QByteArray> encodeBleMessage(
    quint8 type,
    quint32 messageId,
    const QByteArray &json)
{
    QList<QByteArray> packets;

    constexpr qsizetype headerSize = 12;
    constexpr qsizetype payloadSize = 8;

    if (json.isEmpty() || json.size() > 65536)
        return packets;

    const quint16 count = quint16(
        (json.size() + payloadSize - 1)
        / payloadSize
    );

    for (quint16 index = 0; index < count; ++index) {

        QByteArray fragment = json.mid(
            index * payloadSize,
            payloadSize
        );

        QByteArray packet(headerSize, '\0');

        packet[0] = char(1);
        packet[1] = char(type);

        qToLittleEndian<quint32>(
            messageId, packet.data() + 2);

        qToLittleEndian<quint16>(
            index, packet.data() + 6);

        qToLittleEndian<quint16>(
            count, packet.data() + 8);

        qToLittleEndian<quint16>(
            quint16(fragment.size()),
            packet.data() + 10);

        packet.append(fragment);

        packets.append(packet);
    }

    return packets;
}
