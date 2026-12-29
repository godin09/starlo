#pragma once

#include <QDebug>
#include <QElapsedTimer>
#include <QVariantMap>
#include <QStringList>

// Reports only what the existing BlueZ inventory poll observed for this attempt.
class SpeakerPairTrace {
public:
    bool active() const { return !devicePath.isEmpty(); }
    const QString &path() const { return devicePath; }

    void begin(const QString &path, quint64 gen, const QElapsedTimer &started) {
        devicePath = path;
        generation = gen;
        clock = started;
        previous.clear();
        qInfo() << "[SpeakerPair]" << generation << clock.elapsed() << "ms Pair requested";
    }

    void observe(const QVariantMap &props, const QString &error) {
        if (!active()) return;
        QVariantMap sample;
        if (!error.isEmpty()) {
            sample.insert("inventoryError", error);
        } else if (props.isEmpty()) {
            sample.insert("devicePresent", false);
        } else {
            for (const auto key : {"Paired", "Bonded", "Blocked", "ServicesResolved"})
                sample.insert(key, props.value(key));
            const auto uuids = props.value("UUIDs");
            if (uuids.isValid()) {
                const auto list = uuids.toStringList();
                sample.insert("AudioSink", list.contains("0000110b-0000-1000-8000-00805f9b34fb", Qt::CaseInsensitive));
                sample.insert("AudioSource", list.contains("0000110a-0000-1000-8000-00805f9b34fb", Qt::CaseInsensitive));
            } else {
                sample.insert("UUIDs", QStringLiteral("absent"));
            }
        }
        if (sample == previous) return;
        previous = sample;
        qInfo() << "[SpeakerPair]" << generation << clock.elapsed() << "ms inventory" << sample;
    }

    void finish(const QString &reason) {
        if (!active()) return;
        qInfo() << "[SpeakerPair]" << generation << clock.elapsed() << "ms closed" << reason;
        devicePath.clear();
    }

private:
    QString devicePath;
    quint64 generation = 0;
    QElapsedTimer clock;
    QVariantMap previous;
};
