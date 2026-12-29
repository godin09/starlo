#pragma once

#include <QObject>
#include <QSerialPort>
#include <QSerialPortInfo>
#include <QElapsedTimer>
#include <QTimer>
#include <QByteArray>
#include <QDebug>
#include <cmath>

class SerialTelemetry : public QObject
{
public:
    explicit SerialTelemetry(QObject *parent = nullptr)
        : QObject(parent)
    {
        connect(&m_serial, &QSerialPort::readyRead,
                this, [this]() {
            readData();
        });

        connect(&m_serial, &QSerialPort::errorOccurred,
                this, [this](QSerialPort::SerialPortError error) {
            if (error == QSerialPort::ResourceError ||
                error == QSerialPort::DeviceNotFoundError ||
                error == QSerialPort::ReadError) {
                m_fault = true;
                m_lastPacket.invalidate();
            }
        });

        connect(&m_reconnect, &QTimer::timeout,
                this, [this]() {
            maintainConnection();
        });

        m_reconnect.start(2000);

        maintainConnection();
    }

    bool connected() const
    {
        return m_serial.isOpen() && !m_fault;
    }

    bool valid() const
    {
        return connected() &&
               m_lastPacket.isValid() &&
               m_lastPacket.elapsed() < 1500;
    }

    double fuel() const { return m_fuel; }
    double rawFuel() const { return m_rawFuel; }
    double battery() const { return m_battery; }

private:
    void maintainConnection()
    {
        if (m_fault) {
            m_serial.close();
            m_fault = false;
            m_lastPacket.invalidate();
            m_buffer.clear();
            m_discardLine = false;
        }

        if (m_serial.isOpen())
            return;

        QString portName =
            qEnvironmentVariable("VISTEON_SERIAL_PORT");

        if (portName.isEmpty()) {
            QStringList candidates;

            for (const auto &port :
                 QSerialPortInfo::availablePorts()) {

                if (port.portName().startsWith("ttyUSB") ||
                    port.portName().startsWith("ttyACM")) {

                    candidates.append(port.systemLocation());
                }
            }

            // Avoid choosing an arbitrary device if multiple
            // USB serial devices are connected.
            if (candidates.size() != 1)
                return;

            portName = candidates.first();
        }

        m_serial.setPortName(portName);
        m_serial.setBaudRate(QSerialPort::Baud115200);
        m_serial.setDataBits(QSerialPort::Data8);
        m_serial.setParity(QSerialPort::NoParity);
        m_serial.setStopBits(QSerialPort::OneStop);
        m_serial.setFlowControl(QSerialPort::NoFlowControl);

        if (m_serial.open(QIODevice::ReadOnly)) {
            m_fault = false;
            m_buffer.clear();
            m_discardLine = false;
            m_lastPacket.invalidate();

            qInfo() << "[Serial] Connected:" << portName;
        }
    }

    void readData()
    {
        const QByteArray bytes = m_serial.readAll();

        for (char byte : bytes) {
            if (byte == '\n') {
                if (!m_discardLine)
                    parsePacket(m_buffer.trimmed());

                m_buffer.clear();
                m_discardLine = false;

            } else if (!m_discardLine) {

                if (m_buffer.size() < 256) {
                    m_buffer.append(byte);
                } else {
                    m_buffer.clear();
                    m_discardLine = true;
                }
            }
        }
    }

    void parsePacket(const QByteArray &line)
    {
        const auto fields = line.split(',');

        if (fields.size() != 5 ||
            fields[0] != "ADC1")
            return;

        bool okFuel = false;
        bool okBattery = false;
        bool okRawFuel = false;

        const double fuel = fields[1].toDouble(&okFuel);
        const double battery = fields[2].toDouble(&okBattery);
        const double rawFuel = fields[4].toDouble(&okRawFuel);

        if (!okFuel || !okBattery || !okRawFuel)
            return;

        if (!std::isfinite(fuel) ||
            !std::isfinite(battery) ||
            !std::isfinite(rawFuel))
            return;

        if (fuel < 0.0 || fuel > 100.0 ||
            rawFuel < 0.0 || rawFuel > 100.0 ||
            battery < 0.0 || battery > 19.0)
            return;

        const bool wasValid = valid();

        m_fuel = fuel;
        m_rawFuel = rawFuel;
        m_battery = battery;

        m_lastPacket.start();

        if (!wasValid) {
            qInfo() << "[Serial] Valid ADC telemetry received";
        }
    }

    QSerialPort m_serial;
    QTimer m_reconnect;
    QElapsedTimer m_lastPacket;
    QByteArray m_buffer;

    bool m_fault = false;
    bool m_discardLine = false;

    double m_fuel = 0.0;
    double m_rawFuel = 0.0;
    double m_battery = 0.0;
};
