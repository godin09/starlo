#pragma once

#include <QObject>
#include <QProcess>
#include <QElapsedTimer>
#include <QTimer>
#include <QFileInfo>
#include <QStringList>
#include <QDebug>

class StartupAudioController : public QObject
{
    Q_OBJECT
    Q_PROPERTY(bool running READ running NOTIFY started)

public:
    explicit StartupAudioController(QObject *parent = nullptr)
        : QObject(parent)
    {
        connect(&m_probe, &QProcess::finished, this,
            [this](int code, QProcess::ExitStatus status) {

                if (running())
                    return;

                QString sink;

                if (code == 0 && status == QProcess::NormalExit) {
                    const auto lines =
                        QString::fromUtf8(
                            m_probe.readAllStandardOutput()
                        ).split('\n');

                    for (const QString &line : lines) {
                        const auto fields =
                            line.simplified().split(' ');

                        const auto output = qEnvironmentVariable("STARLO_INTRO_SINK");
                        if (fields.size() > 1 && output.startsWith("bluez_output.") &&
                            fields[1] == output) {
                            sink = fields[1];
                            break;
                        }
                    }
                }

                begin(sink);
            });

        connect(&m_probe, &QProcess::errorOccurred, this,
            [this](QProcess::ProcessError) {
                begin(QString());
            });

        connect(&m_player, &QProcess::errorOccurred, this,
            [](QProcess::ProcessError error) {
                qWarning() << "[Startup] Audio error:" << error;
            });

        m_player.setProcessChannelMode(
            QProcess::ForwardedChannels);
    }

    bool running() const
    {
        return m_clock.isValid();
    }

    Q_INVOKABLE void start()
    {
        if (m_requested)
            return;

        m_requested = true;

        if (!QFileInfo(m_audioFile).isReadable()) {
            begin(QString());
            return;
        }

        m_probe.start("pactl", {"list", "short", "sinks"});

        // Never wait for Bluetooth reconnection.
        // Limit the audio availability check to 300 ms.
        QTimer::singleShot(300, this, [this]() {
            if (!running()) {
                begin(QString());

                if (m_probe.state() != QProcess::NotRunning)
                    m_probe.kill();
            }
        });
    }

    Q_INVOKABLE double elapsedSeconds() const
    {
        return running()
            ? m_clock.elapsed() / 1000.0
            : 0.0;
    }

signals:
    void started();

private:
    void begin(const QString &sink)
    {
        if (running())
            return;

        if (!sink.isEmpty()) {
            qInfo() << "[Startup] Bluetooth audio:" << sink;

            m_player.start("pw-play", {
                "--target=" + sink,
                "--properties",
                "{ node.dont-fallback = true "
                "node.dont-reconnect = true }",
                m_audioFile
            });

        } else {
            qInfo() << "[Startup] Audio unavailable."
                       " Continuing silently.";
        }

        m_clock.start();
        emit started();
    }

    bool m_requested = false;

    QElapsedTimer m_clock;
    QProcess m_probe;
    QProcess m_player;

    const QString m_audioFile =
        "/usr/share/visteon/intro.wav";
};
