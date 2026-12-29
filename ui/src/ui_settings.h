#pragma once
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QJsonObject>
#include <QObject>
#include <QSettings>
#include <QStandardPaths>
#include <QTimer>
#include <QUrl>
#include <QVariant>

// Small persistent UI preferences (background, Nova face) and the folder for
// the user's own background pictures:
//   Windows: C:\Users\<you>\Pictures\Visteon     Pi: ~/Pictures/Visteon
// Pictures arrive there by copying, or from the phone app over BLE
// (pi-wallpaper/wallpaper_receiver.py), which reports its progress in
// <folder>/.transfer.json; that is shown as `transfer`.
class UiSettings final : public QObject {
    Q_OBJECT
    Q_PROPERTY(QString picturesFolder READ picturesFolder CONSTANT)
    Q_PROPERTY(QVariantMap transfer READ transfer NOTIFY transferChanged)
public:
    explicit UiSettings(QObject *parent = nullptr) : QObject(parent) {
        connect(&m_poll, &QTimer::timeout, this, &UiSettings::readTransfer);
        m_poll.start(500);
    }
    Q_INVOKABLE QVariant value(const QString &key, const QVariant &fallback) const {
        return QSettings().value("ui/" + key, fallback);
    }
    Q_INVOKABLE void setValue(const QString &key, const QVariant &value) {
        QSettings().setValue("ui/" + key, value);
    }
    QString picturesFolder() const {
        const QString path = QStandardPaths::writableLocation(QStandardPaths::PicturesLocation) + "/Visteon";
        QDir().mkpath(path);
        return QDir::toNativeSeparators(path);
    }
    // Pictures in the folder, newest first, max 12: [{url, name}].
    Q_INVOKABLE QVariantList pictures() const {
        QVariantList out;
        const auto files = folder().entryInfoList({"*.jpg", "*.jpeg", "*.png", "*.webp"}, QDir::Files, QDir::Time);
        for (const auto &f : files) {
            if (out.size() == 12) break;
            out << QVariantMap{{"url", QUrl::fromLocalFile(f.absoluteFilePath()).toString()},
                               {"name", f.completeBaseName()}};
        }
        return out;
    }
    // Deletes one of the user's pictures (only files inside picturesFolder).
    Q_INVOKABLE bool deletePicture(const QString &url) {
        const QFileInfo file(QUrl(url).toLocalFile());
        if (file.absolutePath() != folder().absolutePath() || !QFile::remove(file.absoluteFilePath()))
            return false;
        emit picturesChanged();
        return true;
    }
    // {state: "receiving"|"saved"|"failed", name, received, total, reason, file};
    // empty when there is nothing to show.
    QVariantMap transfer() const { return m_transfer; }

signals:
    void transferChanged();
    void picturesChanged();

private:
    QDir folder() const { return QDir(QDir::fromNativeSeparators(picturesFolder())); }

    void readTransfer() {
        QVariantMap shown;
        QFile file(folder().filePath(".transfer.json"));
        if (file.open(QIODevice::ReadOnly)) {
            QVariantMap t = QJsonDocument::fromJson(file.readAll()).object().toVariantMap();
            const qint64 age = QDateTime::currentSecsSinceEpoch() - t.value("at").toLongLong();
            if (t.value("state") == "receiving" && age >= 70) {   // receiver stopped mid-way
                t["state"] = "failed";
                t["reason"] = "timeout";
                if (age < 85) shown = t;
            } else if (t.value("state") == "receiving" || age < 15) {   // results stay up 15 s
                shown = t;
            }
            if (t.value("state") == "saved" && t.value("id") != m_savedId) {
                m_savedId = t.value("id");
                emit picturesChanged();
            }
        }
        if (shown != m_transfer) {
            m_transfer = shown;
            emit transferChanged();
        }
    }

    QTimer m_poll;
    QVariantMap m_transfer;
    QVariant m_savedId;
};
