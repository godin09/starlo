#pragma once
#include <QDateTime>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <QSet>
#include <QStorageInfo>

struct Reply {
    QString text;
    QJsonObject proposal{};
};

inline bool matches(const QString &text, const QString &pattern)
{
    return text.contains(QRegularExpression(pattern));
}

inline QString numberWithUnit(QJsonValue value, QString unit, double max, int decimals = 1)
{
    if (!value.isDouble() || value.toDouble() < 0 || value.toDouble() > max) return "unavailable";
    return QString::number(value.toDouble(), 'f', decimals) + unit;
}

inline QString durationText(int seconds)
{
    if (seconds < 0) return "unavailable";
    if (seconds < 60) return QString::number(seconds) + " seconds";
    return QString::number(seconds / 60) + " min " + QString::number(seconds % 60) + " s";
}

inline QString machineInfo()
{
    QFile memory("/proc/meminfo");
    QString ram = "RAM unavailable";
    if (memory.open(QIODevice::ReadOnly)) {
        const auto result = QRegularExpression(R"(MemAvailable:\s+(\d+))").match(QString::fromLatin1(memory.readAll()));
        if (result.hasMatch()) ram = QString::number(result.captured(1).toLongLong() / 1024) + " MiB RAM available";
    }
    const auto root = QStorageInfo::root();
    if (root.isValid()) ram += QString(", %1 GiB storage free").arg(root.bytesAvailable()/1073741824.0, 0, 'f', 1);
    QFile temp("/sys/class/thermal/thermal_zone0/temp");
    if (temp.open(QIODevice::ReadOnly)) {
        bool valid;
        double c = temp.readAll().trimmed().toDouble(&valid) / 1000;
        if (valid) ram += QString(", CPU %1 °C").arg(c, 0, 'f', 1);
    }
    return ram;
}

// Each answer uses one fresh snapshot, even for questions covering multiple systems.
struct Cockpit {
    QJsonObject data;
    QJsonObject bt = data.value("bluetooth").toObject();
    QJsonObject media = bt.value("media").toObject();
    QJsonObject volume = bt.value("volume").toObject();
    QJsonObject ble = data.value("ble").toObject();
    QJsonObject destination = data.value("destination").toObject();
    QJsonObject phone = data.value("telephony").toObject();
    QJsonObject call = phone.value("active_call").toObject();

    QString device(const QString &role) const
    {
        const auto address = bt[role].toString();
        if (address.isEmpty()) return "unassigned";
        for (const auto &entry : bt["devices"].toArray()) {
            const auto row = entry.toObject();
            if (row["address"].toString() == address)
                return row["name"].toString("Unnamed") + (row["connected"].toBool() ? " connected" : " disconnected");
        }
        return "selected device unavailable";
    }

    QString facts(const QString &topic) const
    {
        if (topic == "system") return machineInfo();
        if (data.isEmpty()) return "Cluster backend unavailable.";
        if (topic == "clock") {
            const auto clock = QTime::fromString(data["clock"].toString(),"HH:mm:ss");
            return clock.isValid() ? "Pi clock " + clock.toString("HH:mm:ss") + ", " + QDate::currentDate().toString(Qt::ISODate)
                                   : "Clock unavailable.";
        }
        if (topic == "sensors") {
            if (!data["sensor_valid"].toBool()) return "No fresh sensor readings.";
            return QString("Fuel %1, battery %2, voltage %3. Source %4.")
                .arg(numberWithUnit(data["fuel"],"%",100), numberWithUnit(data["battery_percent"],"%",100),
                     numberWithUnit(data["battery"]," V",19), data["sensor_source"].toString("unknown"));
        }
        if (topic == "music") {
            if (!media["available"].toBool()) return "Phone media unavailable. " + bt["music_connection"].toString();
            QStringList parts{media["playback"].toString("Track"), media["title"].toString().simplified().isEmpty()
                                   ? "Title unavailable" : media["title"].toString().simplified()};
            for (auto field : {"artist","album"}) {
                const auto label = media[field].toString().simplified();
                if (!label.isEmpty()) parts << label;
            }
            if (media["duration_ms"].isDouble())
                parts << durationText(media["position_ms"].toInt(-1000)/1000) + " of " + durationText(media["duration_ms"].toInt()/1000);
            return parts.join(" · ");
        }
        if (topic == "sound") {
            QStringList parts{"Selected output " + bt["output_mode"].toString("unknown")};
            if (volume["available"].toBool()) {
                parts << "Volume " + numberWithUnit(volume["percent"],"%",100,0);
                if (volume["muted"].toBool()) parts << "Speaker muted";
            } else parts << "Output level unavailable";
            if (!bt["routing_status"].toString().isEmpty()) parts << bt["routing_status"].toString();
            if (bt["output_mode"] == "aux") parts << "Check the cable and physical AUX input";
            else parts << "Speaker " + device("speaker");
            return parts.join(". ");
        }
        if (topic == "links")
            return "Music phone " + device("music") + ". Navigation phone " + device("selected")
                + ". App " + (ble["connected"].toBool() ? "linked" : "offline") + ". Speaker " + device("speaker") + ".";
        if (topic == "gps") {
            const auto pos = ble["position"].toObject();
            const double lat = pos["latitude"].toDouble(999), lon = pos["longitude"].toDouble(999);
            if (!ble["position_valid"].toBool() || qAbs(lat)>90 || qAbs(lon)>180)
                return "No fresh GPS position. Check the phone app.";
            QString answer = QString("GPS %1, %2").arg(lat,0,'f',5).arg(lon,0,'f',5);
            if (pos["speed_kmh"].isDouble()) answer += ", " + numberWithUnit(pos["speed_kmh"]," km/h",1000);
            if (pos["heading"].isDouble()) answer += ", heading " + numberWithUnit(pos["heading"],"°",360,0);
            if (pos["accuracy_m"].isDouble()) answer += ", accuracy " + numberWithUnit(pos["accuracy_m"]," m",100000);
            return answer;
        }
        if (topic == "route") {
            if (!ble["navigation_ready"].toBool()) return "No fresh active guidance.";
            const auto nav = ble["navigation"].toObject();
            const auto remaining = nav["remaining_time_s"].toInt(-1);
            QString info = "Next turn: " + nav["maneuver"].toString("unavailable");
            if (!nav["street"].toString().isEmpty()) info += " · " + nav["street"].toString();
            if (nav["distance_m"].isDouble()) info += " in " + numberWithUnit(nav["distance_m"]," m",10000000,0);
            info += ". Remaining: " + numberWithUnit(nav["remaining_m"]," m",10000000,0) + ", " + durationText(remaining);
            const auto clock = QTime::fromString(data["clock"].toString(),"HH:mm:ss");
            if (clock.isValid() && remaining >= 0) info += " ETA by Pi clock " + clock.addSecs(remaining).toString("HH:mm");
            if (!ble["route_ready"].toBool()) info += " Route geometry unavailable.";
            return info;
        }
        if (topic == "places") {
            if (!destination["available"].toBool()) return "Connect the navigation app for place search.";
            QStringList rows;
            for (const auto &r : destination["rows"].toArray())
                rows << QString::number(rows.size()+1) + ". " + r.toString();
            return rows.isEmpty() ? destination["status"].toString("Search ready.") : rows.join("  ");
        }
        if (topic == "calls") {
            QString status = phone["status"].toString("Call service unavailable");
            if (phone["has_active_call"].toBool())
                status = call["state"].toString() + " " + call["name"].toString("Unknown caller")
                    + ", " + durationText(call["duration_s"].toInt(-1));
            return status + ". Call mode " + phone["audio_mode"].toString("unknown")
                + (phone["mic_available"].toBool() ? ". Microphone detected." : ". Microphone unavailable.");
        }
        if (topic == "history") {
            QStringList entries;
            for (const auto &row : phone["recent_calls"].toArray()) {
                const auto obj = row.toObject();
                const auto name = obj["name"].toString();
                entries << (name.isEmpty() ? "Unknown" : name) + " " + obj["outcome"].toString();
                if (entries.size() == 3) break;
            }
            return entries.isEmpty() ? "No recent calls available." : "Cluster history: " + entries.join(", ");
        }
        return "No verified reading for that.";
    }

    Reply contact(const QString &name, bool dial) const
    {
        const auto target = phone["dial_target"].toString();
        const auto match = QRegularExpression("dev_([0-9A-Fa-f]{2}(?:_[0-9A-Fa-f]{2}){5})$").match(target);
        if (!match.hasMatch()) return {"No calling phone ready."};
        const auto runtime = qEnvironmentVariable("XDG_RUNTIME_DIR");
        QFile file(runtime + "/visteon-pbap/phonebook.json");
        if (runtime.isEmpty() || !file.open(QIODevice::ReadOnly)) return {"Refresh Phone > Contacts."};
        const auto book = QJsonDocument::fromJson(file.readAll()).object();
        if (book["mac"].toString().compare(match.captured(1).replace('_', ':'), Qt::CaseInsensitive) != 0)
            return {"Waiting for this phone's contacts."};
        QSet<QString> numbers;
        const auto contacts = book["contact_list"].toArray();
        if (name.isEmpty()) return {QString("%1 synced phonebook entries.").arg(contacts.size())};
        QString display;
        for (const auto &row : contacts) {
            const auto item = row.toObject();
            const auto label = item["name"].toString().simplified();
            if (label.compare(name,Qt::CaseInsensitive) != 0) continue;
            QString number = item["number"].toString();
            number.remove(QRegularExpression("[ ().-]"));
            if (matches(number,"^\\+?[0-9]{1,15}$")) {
                numbers.insert(number);
                display = label;
            }
        }
        if (numbers.isEmpty()) return {"No exact match. Check Phone > Contacts."};
        if (numbers.size()>1) return {"Multiple numbers found. Choose one in Phone > Contacts."};
        if (!dial) return {"Found " + display + " in synced contacts."};
        if (phone["has_active_call"].toBool() || phone["dial_pending"].toBool()) return {"Phone busy."};
        const auto number = *numbers.cbegin();
        return {"Call " + display + " ending in " + number.right(4) + "?",
                {{"kind","dial"},{"target",target},{"number",number},{"label","Call"}}};
    }
};
