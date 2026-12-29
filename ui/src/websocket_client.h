#ifndef WEBSOCKET_CLIENT_H
#define WEBSOCKET_CLIENT_H

#include <QObject>
#include <QWebSocket>
#include <QTimer>
#include <QUrl>
#include <QJsonObject>
#include <QJsonDocument>

class WebSocketClient : public QObject {
    Q_OBJECT
public:
    explicit WebSocketClient(const QUrl &url, QObject *parent = nullptr);
    void start();
    void sendCommand(const QJsonObject &cmd);

signals:
    void telemetryReceived(const QJsonObject &data);
    void connectionStatusChanged(bool connected);

private slots:
    void onConnected();
    void onDisconnected();
    void onTextMessageReceived(const QString &message);
    void onReconnectTimeout();

private:
    QUrl m_url;
    QWebSocket m_webSocket;
    QTimer m_reconnectTimer;
    bool m_isConnected;
};

#endif // WEBSOCKET_CLIENT_H
