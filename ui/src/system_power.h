#pragma once
#include <QObject>
#include <QProcess>

class SystemPower final : public QObject {
    Q_OBJECT
    Q_PROPERTY(QString status READ status NOTIFY statusChanged)
    Q_PROPERTY(bool pending READ pending NOTIFY statusChanged)
public:
    SystemPower() {
        connect(&process, &QProcess::errorOccurred, this, [this](QProcess::ProcessError) {
            setStatus(false, QStringLiteral("Power action failed. Try again."));
        });
        connect(&process, &QProcess::finished, this, [this](int code, QProcess::ExitStatus exitStatus) {
            if (exitStatus != QProcess::NormalExit || code != 0)
                setStatus(false, QStringLiteral("Power action rejected. Check system permissions."));
        });
    }
    QString status() const { return message; }
    bool pending() const { return requested; }
    Q_INVOKABLE void shutdown() {
        if (requested) return;
        setStatus(true, QStringLiteral("Shutting down…"));
        process.start(QStringLiteral("/usr/bin/sudo"),
                      {QStringLiteral("-n"), QStringLiteral("/usr/bin/systemctl"), QStringLiteral("poweroff")});
    }
    Q_INVOKABLE void reboot() {
        if (requested) return;
        setStatus(true, QStringLiteral("Restarting…"));
        process.start(QStringLiteral("/usr/bin/sudo"),
                      {QStringLiteral("-n"), QStringLiteral("/usr/bin/systemctl"), QStringLiteral("reboot")});
    }
signals:
    void statusChanged();
private:
    void setStatus(bool busy, const QString &text) {
        requested = busy;
        message = text;
        emit statusChanged();
    }
    QProcess process;
    QString message;
    bool requested = false;
};
