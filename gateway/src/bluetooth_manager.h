#pragma once

#include <QJsonArray>
#include <QJsonObject>
#include <QList>
#include <QRegularExpression>
#include <QSettings>
#include <QStandardPaths>
#include <QStringList>
#include <QVariantMap>

// Local bench policy: a bond alone does not grant navigation authorization.
// The user explicitly selects one bonded device on the local touchscreen.
struct BluetoothDevice {
    QString path;
    QString address;
    QString name;
    QString icon;
    QStringList uuids;
    bool paired = false;
    bool bonded = false;
    bool connected = false;
    bool blocked = false;
    bool discovered = false;
    bool isSensor() const {
        return uuids.contains("7f520000-9b3d-4fa2-8c1e-6d5b02a10001", Qt::CaseInsensitive)
            || uuids.contains("8f6d0001-7d2b-4f6a-9c3e-1a2b3c4d5e6f", Qt::CaseInsensitive);
    }
    bool phoneCandidate() const {
        if (paired || bonded || blocked || !discovered ||
            !QRegularExpression("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$").match(address).hasMatch()) return false;
        if (isSensor()) return false;
        const bool source = uuids.contains("0000110a-0000-1000-8000-00805f9b34fb", Qt::CaseInsensitive);
        return !icon.startsWith("audio-") && (icon == "phone" || source);
    }
    bool speakerCandidate() const {
        if (isSensor()) return false;
        if (paired || bonded || blocked || !discovered ||
            !QRegularExpression("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$").match(address).hasMatch()) return false;
        const bool source = uuids.contains("0000110a-0000-1000-8000-00805f9b34fb", Qt::CaseInsensitive);
        const bool sink = uuids.contains("0000110b-0000-1000-8000-00805f9b34fb", Qt::CaseInsensitive);
        return !source && (sink || icon == "audio-card" || icon == "audio-headphones" ||
                           icon == "audio-headset" || icon == "audio-speakers" || icon == "audio-hifi");
    }
    bool audioEligible(bool output) const {
        if (!paired || !bonded || blocked ||
            !QRegularExpression("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$").match(address).hasMatch()) return false;
        if (isSensor()) return false;
        const bool source = uuids.contains("0000110a-0000-1000-8000-00805f9b34fb", Qt::CaseInsensitive);
        const bool sink = uuids.contains("0000110b-0000-1000-8000-00805f9b34fb", Qt::CaseInsensitive);
        return output ? (sink && !source) : (source && !icon.startsWith("audio-"));
    }
    bool eligible() const {
        if (!paired || !bonded || blocked ||
            !QRegularExpression("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$").match(address).hasMatch())
            return false;
        if (isSensor())
            return false; // dedicated ESP32 service
        const bool sink = uuids.contains("0000110b-0000-1000-8000-00805f9b34fb", Qt::CaseInsensitive);
        const bool source = uuids.contains("0000110a-0000-1000-8000-00805f9b34fb", Qt::CaseInsensitive);
        return !(sink && !source) && !icon.startsWith("audio-");
    }
};



inline bool deferSensorScan(bool bluetooth, const QString &state, qint64 age) {
    return bluetooth && state == QStringLiteral("RUNNING") && age >= 0 && age < 6000;
}
class AdapterHealth {
    int samples = 0;
    QString reason = "Checking Bluetooth radio";
public:
    void observe(bool inventory, const QVariantMap &adapter) {
        const auto power = adapter.value("Powered");
        if (!inventory || power.metaType().id() != QMetaType::Bool) {
            samples = 0;
            reason = "Bluetooth radio unavailable";
        } else if (!power.toBool()) {
            samples = 0;
            reason = "Bluetooth radio off";
        } else {
            if (samples < 2) ++samples;
            reason = ready() ? QString{} : QStringLiteral("Bluetooth starting");
        }
    }
    bool ready() const { return samples == 2; }
    QString status() const { return reason; }
};

class BluetoothManager {
public:
    AdapterHealth radio;

public:
    explicit BluetoothManager(const QString &file = {})
        : settings(file.isEmpty() ? QStandardPaths::writableLocation(QStandardPaths::AppConfigLocation)
                                    + "/bluetooth.ini" : file, QSettings::IniFormat) {
        settings.setAtomicSyncRequired(true);
        const QString saved = settings.value("navigation/selected").toString().toUpper();
        if (QRegularExpression("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$").match(saved).hasMatch())
            selected = saved;
        // Never restore two different active phones. A legacy conflict needs a local choice.
        music = loadAddress("audio/music");
        if (music != selected) {
            selected.clear(); music.clear();
            status = "Choose one saved phone for calls, music and navigation";
        }
        speaker = loadAddress("audio/speaker");
    }
    void update(const QList<BluetoothDevice> &next, bool ok) {
        devices = ok ? next : QList<BluetoothDevice>{};
        available = ok;
        if (ok && forgetAcknowledged && !forgetting.isEmpty()) {
            bool stillBonded = false;
            for (const auto &d : devices)
                if (d.address == forgetting && (d.paired || d.bonded)) stillBonded = true;
            if (!stillBonded) {
                forgetting.clear(); forgetAcknowledged = false;
                forgetStatus = "Device forgotten";
            }
        }
    }
    bool select(const QString &address) {
        if (!address.isEmpty() && address == forgetting) return false;
        if (!address.isEmpty()) {
            int count = 0;
            for (const auto &d : devices)
                if (d.address == address && d.eligible() && (d.icon=="phone" || d.audioEligible(false))) ++count;
            if (!available || count != 1 || forgetPath(address).isEmpty()) {
                status = "Select an available bonded device";
                return false;
            }
        }
        if (address == selected) return true;
        settings.setValue("navigation/selected", address);
        settings.setValue("audio/music", address);
        settings.sync();
        if (settings.status() != QSettings::NoError) {
            selected.clear(); music.clear();
            status = "Cannot save selection; navigation authorization cleared";
            return false;
        }
        selected = music = address;
        status = address.isEmpty() ? "Phone disconnected" : "One phone for music, calls and navigation";
        audioStatus = status;
        return true;
    }
    bool selectAudio(const QString &address, bool output) {
        if (!address.isEmpty() && address == forgetting) return false;
        if (!output) return select(address);
        QString &choice = speaker;
        if (!address.isEmpty() && audioPath(address, output).isEmpty()) {
            audioStatus = "Choose a compatible bonded audio device";
            return false;
        }
        if (choice == address) return true;
        settings.setValue(output ? "audio/speaker" : "audio/music", address);
        settings.sync();
        if (settings.status() != QSettings::NoError) {
            choice.clear(); audioStatus = "Audio preference could not be saved"; return false;
        }
        choice = address;
        audioStatus = address.isEmpty() ? "Audio approval cleared for new requests" : "Audio device approved; automatic connection enabled";
        return true;
    }
    bool useConfirmedPhone(const QString &path) {
        if (!confirmedPhone(path)) return false;
        for (const auto &d: devices) if (d.path==path) return select(d.address);
        return false;
    }
    bool currentPhone(const QString &path) const {
        return !path.isEmpty() && path==peer() && selected==music;
    }
    QStringList otherPhones() const {
        QStringList out;
        if (!available) return out;
        for (const auto &d: devices)
            if (d.connected && d.address!=selected && d.address!=speaker && d.eligible()
                && (d.icon=="phone" || d.audioEligible(false)) && forgetPath(d.address)==d.path)
                out.append(d.path);
        return out;
    }
    QString forgetPath(const QString &address) const {
        if (!available || !forgetting.isEmpty() || address.isEmpty()) return {};
        int count = 0;
        QString path;
        for (const auto &d : devices) {
            if (d.address != address) continue;
            ++count;
            if (d.eligible() || d.audioEligible(false) || d.audioEligible(true)) path = d.path;
        }
        return count == 1 ? path : QString{};
    }
    QString beginForget(const QString &address) {
        const auto path = forgetPath(address);
        if (path.isEmpty()) return {};
        // Revoke the selected roles before asking BlueZ to remove the bond.
        bool ok = true;
        if (selected == address) ok = select(QString{}) && ok;
        if (music == address) ok = selectAudio(QString{}, false) && ok;
        if (speaker == address) ok = selectAudio(QString{}, true) && ok;
        if (!ok) { forgetStatus = "Could not save revoked roles; removal not started"; return {}; }
        forgetting = address;
        ++forgetGeneration;
        forgetAcknowledged = false;
        forgetStatus = "Removing device...";
        return path;
    }
    void finishForget(bool success, const QString &error = {}) {
        if (forgetting.isEmpty()) return;
        if (success) {
            forgetAcknowledged = true;
            forgetStatus = "Removal accepted; checking inventory";
        } else {
            forgetting.clear(); forgetAcknowledged = false;
            forgetStatus = "Removal not confirmed; approvals cleared. " + error;
        }
    }
    QString forgettingAddress() const { return forgetting; }
    quint64 removalGeneration() const { return forgetGeneration; }
    QString audioSelection(bool output) const { return output ? speaker : music; }
    QString outputMode() const {
        return settings.value("audio/output", "bluetooth").toString() == "aux" ? "aux" : "bluetooth";
    }
    bool setOutputMode(const QString &mode) {
        if (mode != "aux" && mode != "bluetooth") return false;
        settings.setValue("audio/output", mode);
        settings.sync();
        return settings.status() == QSettings::NoError;
    }
    bool inventoryAvailable() const { return available; }
    QString approvedAudioPath(bool output) const { return audioPath(audioSelection(output), output); }
    QString resolveAudioPath(const QString &address, bool output) const { return audioPath(address, output); }
    bool authorizeAudio(const QString &path, const QString &uuid) const {
        if (path.isEmpty()) return false;
        const QString service = uuid.toLower();
        const QStringList common = {"0000110d-0000-1000-8000-00805f9b34fb", "0000110c-0000-1000-8000-00805f9b34fb", "0000110e-0000-1000-8000-00805f9b34fb", "0000110f-0000-1000-8000-00805f9b34fb"};
        const bool input = path == audioPath(music, false);
        const bool output = path == audioPath(speaker, true);
        return (common.contains(service) && (input || output)) ||
            (input && service == "0000110b-0000-1000-8000-00805f9b34fb") ||
            (output && service == "0000110a-0000-1000-8000-00805f9b34fb");
    }
    bool authorizeTelephony(const QString &path, const QString &uuid) const {
        if (path.isEmpty()) return false;
        const QString service = uuid.toLower();
        const bool hfp = service == "0000111e-0000-1000-8000-00805f9b34fb" ||
                         service == "0000111f-0000-1000-8000-00805f9b34fb";
        if (!hfp) return false;
        const bool approvedMusicPhone = !music.isEmpty() && path == audioPath(music, false);
        const bool approvedNavPhone = !selected.isEmpty() && path == peer();
        return selected==music && (approvedMusicPhone || approvedNavPhone);
    }
    QString peer() const {
        QString result;
        int count = 0;
        if (!available || selected.isEmpty()) return {};
        for (const auto &d : devices) {
            if (d.address != selected || !d.eligible()) continue;
            ++count;
            if (d.connected) result = d.path;
        }
        return count == 1 ? result : QString{};
    }
    QString phoneCandidatePath(const QString &address) const {
        if (!available || address.isEmpty()) return {};
        int count = 0;
        QString path;
        for (const auto &d : devices) {
            if (d.address != address) continue;
            ++count;
            if (d.phoneCandidate()) path = d.path;
        }
        return count == 1 ? path : QString{};
    }

    QJsonArray phoneCandidates() const {
        QJsonArray rows;
        if (!available) return rows;
        for (const auto &d : devices) {
            if (rows.size() >= 30) break;
            if (!d.phoneCandidate() || phoneCandidatePath(d.address) != d.path) continue;
            rows.append(QJsonObject{{"address", d.address}, {"name", d.name}});
        }
        return rows;
    }

    bool confirmedPhone(const QString &path) const {
        if (!available || path.isEmpty()) return false;
        int count = 0;
        bool valid = false;
        for (const auto &d : devices) {
            if (d.path != path) continue;
            ++count;
            valid = d.eligible();
        }
        return count == 1 && valid;
    }

    QString speakerCandidatePath(const QString &address) const {
        if (!available || address.isEmpty()) return {};
        int count = 0;
        QString path;
        for (const auto &d : devices) {
            if (d.address != address) continue;
            ++count;
            if (d.speakerCandidate()) path = d.path;
        }
        return count == 1 ? path : QString{};
    }
    bool confirmedSpeaker(const QString &path) const {
        if (!available || path.isEmpty()) return false;
        int count = 0;
        QString address;
        for (const auto &d : devices) {
            if (d.path != path) continue;
            ++count;
            if (d.audioEligible(true)) address = d.address;
        }
        return count == 1 && !address.isEmpty() && audioPath(address, true) == path;
    }
    QJsonArray speakerCandidates() const {
        QJsonArray rows;
        if (!available) return rows;
        for (const auto &d : devices) {
            if (rows.size() >= 30) break;
            if (!d.speakerCandidate() || speakerCandidatePath(d.address) != d.path) continue;
            rows.append(QJsonObject{{"address", d.address}, {"name", d.name}});
        }
        return rows;
    }
    QJsonObject snapshot() const {
        QJsonArray rows;
        for (const auto &d : devices) {
            if (!d.paired || !d.bonded) continue;
            rows.append(QJsonObject{{"address", d.address}, {"name", d.name},
                {"connected", d.connected}, {"eligible", d.eligible() && (d.icon=="phone" || d.audioEligible(false))},
                {"selected", d.address == selected},
                {"music_eligible", d.audioEligible(false)}, {"speaker_eligible", d.audioEligible(true)},
                {"music_selected", d.address == music}, {"speaker_selected", d.address == speaker},
                {"forget_eligible", !forgetPath(d.address).isEmpty()}});
        }
        return {{"available", available}, {"devices", rows},
                {"selected", selected}, {"status", status},
                {"music", music}, {"speaker", speaker}, {"audio_status", audioStatus}, {"output_mode", outputMode()},
                {"forgetting", forgetting}, {"forget_status", forgetStatus}};
    }
private:
    QString loadAddress(const QString &key) const {
        const QString value = settings.value(key).toString().toUpper();
        return QRegularExpression("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$").match(value).hasMatch() ? value : QString{};
    }
    QString audioPath(const QString &address, bool output) const {
        if (!available || address.isEmpty()) return {};
        int count = 0;
        QString path;
        for (const auto &d : devices) {
            if (d.address != address) continue;
            ++count;
            if (d.audioEligible(output)) path = d.path;
        }
        return count == 1 ? path : QString{};
    }
    QSettings settings;
    QList<BluetoothDevice> devices;
    QString selected, music, speaker, audioStatus;
    QString status, forgetting, forgetStatus;
    quint64 forgetGeneration = 0;
    bool forgetAcknowledged = false;
    bool available = false;
};
