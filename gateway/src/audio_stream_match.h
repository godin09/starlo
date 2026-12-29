#pragma once
#include <QJsonObject>
#include <QString>

inline bool isApprovedPhoneStream(const QJsonObject &properties,
                                  const QString &address, const QString &phoneName)
{
    if (address.isEmpty()) return false;
    const auto reportedAddress = properties.value("api.bluez5.address").toString();
    if (!reportedAddress.isEmpty()) return reportedAddress.compare(address, Qt::CaseInsensitive) == 0;
    QString key = address;
    key.replace(':', '_');
    const auto node = properties.value("node.name").toString();
    if (node.startsWith("bluez_input.", Qt::CaseInsensitive))
        return node.startsWith("bluez_input." + key + ".", Qt::CaseInsensitive);
    // PipeWire's Pulse compatibility layer can omit the Bluetooth node name.
    // The installed phone stream is labelled "<phone name> (codec SBC)".
    const auto media = properties.value("media.name").toString();
    return !phoneName.isEmpty() && media.startsWith(phoneName + " (codec ") && media.endsWith(')');
}
