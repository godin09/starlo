#include "websocket_client.h"
#include <QDebug>

WebSocketClient::WebSocketClient(const QUrl &url, QObject *parent)
    : QObject(parent), m_url(url), m_isConnected(false) {
    
    connect(&m_webSocket, &QWebSocket::connected, this, &WebSocketClient::onConnected);
    connect(&m_webSocket, &QWebSocket::disconnected, this, &WebSocketClient::onDisconnected);
    connect(&m_webSocket, &QWebSocket::textMessageReceived, this, &WebSocketClient::onTextMessageReceived);

    m_reconnectTimer.setInterval(1000); // Retry every 1s
    connect(&m_reconnectTimer, &QTimer::timeout, this, &WebSocketClient::onReconnectTimeout);
}

void WebSocketClient::start() {
    qDebug() << "[WebSocket] Connecting to" << m_url.toString();
    m_reconnectTimer.start();
    m_webSocket.open(m_url);
}

void WebSocketClient::sendCommand(const QJsonObject &cmd) {
    if (m_isConnected) {
        QJsonDocument doc(cmd);
        m_webSocket.sendTextMessage(doc.toJson(QJsonDocument::Compact));
    }
}

void WebSocketClient::onConnected() {
    qDebug() << "[WebSocket] Connected successfully.";
    m_isConnected = true;
    m_reconnectTimer.stop();
    emit connectionStatusChanged(true);
}

void WebSocketClient::onDisconnected() {
    qDebug() << "[WebSocket] Disconnected. Reconnecting in 1s...";
    m_isConnected = false;
    emit connectionStatusChanged(false);
    m_reconnectTimer.start();
}

void WebSocketClient::onTextMessageReceived(const QString &message) {
    QJsonParseError error;
    QJsonDocument doc = QJsonDocument::fromJson(message.toUtf8(), &error);
    if (error.error == QJsonParseError::NoError && doc.isObject()) {
        emit telemetryReceived(doc.object());
    }
}

void WebSocketClient::onReconnectTimeout() {
    if (!m_isConnected && m_webSocket.state() == QAbstractSocket::UnconnectedState) {
        m_webSocket.open(m_url);
    }
}
