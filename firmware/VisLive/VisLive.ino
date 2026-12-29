#include <Arduino.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <DHT.h>
#include <math.h>

// ==========================================
// DEVICE CONFIGURATION
// ==========================================

#define DEVICE_NAME "VisteonSensor"

// Fuel sensor
#define PIN_FUEL_ADC 34

// Battery monitoring
#define PIN_BATTERY_ADC 36

// HC-SR04
#define PIN_TRIG 5
#define PIN_ECHO 18

// DHT22 - 3 PIN DIGITAL SENSOR
#define DHT_PIN 4  // DATA on D4 (GPIO4), ESP32 Dev Module
#define DHT_TYPE DHT22

// Status LED
#define PIN_STATUS_LED 2

// ==========================================
// BLE UUIDs
// ==========================================

#define SERVICE_UUID \
"8f6d0001-7d2b-4f6a-9c3e-1a2b3c4d5e6f"

#define FUEL_UUID \
"8f6d0002-7d2b-4f6a-9c3e-1a2b3c4d5e6f"

#define BATTERY_PERCENT_UUID \
"8f6d0003-7d2b-4f6a-9c3e-1a2b3c4d5e6f"

#define TEMPERATURE_UUID \
"8f6d0005-7d2b-4f6a-9c3e-1a2b3c4d5e6f"

#define HUMIDITY_UUID \
"8f6d0006-7d2b-4f6a-9c3e-1a2b3c4d5e6f"

#define DISTANCE_UUID \
"8f6d0007-7d2b-4f6a-9c3e-1a2b3c4d5e6f"

#define TANK_LEVEL_UUID \
"8f6d0008-7d2b-4f6a-9c3e-1a2b3c4d5e6f"

// ==========================================
// FUEL SENSOR CALIBRATION
// ==========================================

#define ADC_MAX_VALUE 4095.0f
#define ADC_REFERENCE 3.3f

#define FUEL_VOLTAGE_EMPTY 0.50f
#define FUEL_VOLTAGE_FULL  2.80f

// ==========================================
// BATTERY CALIBRATION
// ==========================================

const float R1 = 140000.0f;
const float R2 = 140000.0f;

const float DIVIDER_RATIO = (R1 + R2) / R2;

const float MIN_VOLTAGE = 3.0f;
const float MAX_VOLTAGE = 4.2f;

// ==========================================
// ULTRASONIC CALIBRATION
// ==========================================

const float DIST_EMPTY_CM = 20.0f;
const float DIST_FULL_CM = 4.0f;

const int SAMPLES = 7;

const float MIN_VALID_CM = 2.0f;
const float MAX_VALID_CM = 400.0f;

const unsigned long ECHO_TIMEOUT_US = 30000;

// ==========================================
// SENSOR TIMING
// ==========================================

#define FUEL_INTERVAL_MS 100
#define BATTERY_INTERVAL_MS 1000
#define DHT_INTERVAL_MS 2500
#define ULTRASONIC_INTERVAL_MS 500

// ==========================================
// SENSOR OBJECTS
// ==========================================

DHT dht(DHT_PIN, DHT_TYPE);

// ==========================================
// BLE CHARACTERISTICS
// ==========================================

BLECharacteristic *fuelCharacteristic;
BLECharacteristic *batteryPercentCharacteristic;

BLECharacteristic *temperatureCharacteristic;
BLECharacteristic *humidityCharacteristic;

BLECharacteristic *distanceCharacteristic;
BLECharacteristic *tankLevelCharacteristic;

bool deviceConnected = false;

// ==========================================
// SENSOR VALUES
// ==========================================

float filteredFuel = 65.0f;

float batteryPercent = 0.0f;

float temperature = NAN;
float humidity = NAN;

float distance = -1.0f;
float tankLevel = -1.0f;

// ==========================================
// LAST NOTIFIED VALUES
// ==========================================

float lastFuel = -1.0f;
float lastBatteryPercent = -1.0f;

float lastTemperature = -1000.0f;
float lastHumidity = -1000.0f;

float lastDistance = -1.0f;
float lastTankLevel = -1.0f;

// ==========================================
// TIMING VARIABLES
// ==========================================

unsigned long previousFuel = 0;
unsigned long previousBattery = 0;
unsigned long previousDHT = 0;
unsigned long previousUltrasonic = 0;

// ==========================================
// BLE CALLBACKS
// ==========================================

class MyServerCallbacks : public BLEServerCallbacks {

    void onConnect(BLEServer *server) override {

        deviceConnected = true;

        Serial.println("[BLE] Raspberry Pi connected");
    }

    void onDisconnect(BLEServer *server) override {

        deviceConnected = false;

        Serial.println("[BLE] Raspberry Pi disconnected");

        server->startAdvertising();
    }
};

// ==========================================
// ADC VOLTAGE READING
// ==========================================

float readAdcVoltage(int pin) {

    uint32_t total = 0;

    const int samples = 16;

    for (int i = 0; i < samples; i++) {

        total += analogRead(pin);

        delayMicroseconds(150);
    }

    float average = (float)total / samples;

    return (average / ADC_MAX_VALUE) * ADC_REFERENCE;
}

// ==========================================
// FUEL SENSOR
// ==========================================

float readFuelPercentage() {

    float fuelVoltage = readAdcVoltage(PIN_FUEL_ADC);

    float percentage =
        ((fuelVoltage - FUEL_VOLTAGE_EMPTY) /
        (FUEL_VOLTAGE_FULL - FUEL_VOLTAGE_EMPTY)) * 100.0f;

    return constrain(percentage, 0.0f, 100.0f);
}

// ==========================================
// BATTERY MONITORING
// Actual 140K + 140K divider circuit
// ==========================================

void readBattery() {

    uint32_t total = 0;

    const int samples = 100;

    for (int i = 0; i < samples; i++) {

        total += analogReadMilliVolts(PIN_BATTERY_ADC);

        delay(5);
    }

    float adcVoltage =
        (total / (float)samples) / 1000.0f;

    float batteryVoltage =
        adcVoltage * DIVIDER_RATIO;

    batteryPercent =
        ((batteryVoltage - MIN_VOLTAGE) /
        (MAX_VOLTAGE - MIN_VOLTAGE)) * 100.0f;

    batteryPercent = constrain(
        batteryPercent,
        0.0f,
        100.0f
    );

    // Match the existing divider fault limits. A measured empty cell can
    // still report 0%. A disconnected input must not claim an empty cell.
    bool batteryValid = isfinite(batteryVoltage) &&
                        batteryVoltage >= 0.5f && batteryVoltage <= 4.25f;
    String value = batteryValid ? String(batteryPercent, 1) : String("NA");

    batteryPercentCharacteristic->setValue(value.c_str());

    Serial.println("----------- BATTERY -----------");

    Serial.print("ADC Voltage     : ");
    Serial.print(adcVoltage, 3);
    Serial.println(" V");

    Serial.print("Battery Voltage : ");
    Serial.print(batteryVoltage, 3);
    Serial.println(" V");

    Serial.print("Battery Level   : ");
    Serial.print(value);
    Serial.println(" %");

    if (batteryVoltage < 0.5f) {

        Serial.println("Status: Battery Not Detected");
    }
    else if (batteryVoltage < 3.0f) {

        Serial.println("Status: Low Battery");
    }
    else if (batteryVoltage > 4.25f) {

        Serial.println("Status: Check Wiring / Voltage");
    }
    else {

        Serial.println("Status: Normal");
    }

    if (deviceConnected) {

        if (!batteryValid) {
            if (lastBatteryPercent >= 0) batteryPercentCharacteristic->notify();
            lastBatteryPercent = -1.0f;
        } else if (lastBatteryPercent < 0 ||
            fabsf(batteryPercent - lastBatteryPercent) >= 0.5f) {

            batteryPercentCharacteristic->notify();

            lastBatteryPercent = batteryPercent;
        }
    }
}

// ==========================================
// DHT22 TEMPERATURE AND HUMIDITY
// 3-PIN DIGITAL SENSOR
// ==========================================

void readDHT22() {

    // One new frame per cycle. The humidity getter reuses that same frame.
    float newTemperature = dht.readTemperature(false, true);

    float newHumidity = dht.readHumidity();

    if (!isfinite(newTemperature) ||
        !isfinite(newHumidity) ||
        newTemperature < -40.0f ||
        newTemperature > 80.0f ||
        newHumidity < 0.0f ||
        newHumidity > 100.0f) {

        bool wasValid = isfinite(temperature);
        temperature = humidity = NAN;
        lastTemperature = lastHumidity = -1000.0f;
        temperatureCharacteristic->setValue("NA");
        humidityCharacteristic->setValue("NA");
        if (deviceConnected && wasValid) {
            temperatureCharacteristic->notify();
            humidityCharacteristic->notify();
        }
        Serial.printf("[DHT22] Sensor reading failed GPIO=%d idle=%d; retrying\n",
                      DHT_PIN, digitalRead(DHT_PIN));
        dht.begin();

        return;
    }

    temperature = newTemperature;
    humidity = newHumidity;

    String tempValue = String(temperature, 1);
    String humidityValue = String(humidity, 1);

    temperatureCharacteristic->setValue(
        tempValue.c_str()
    );

    humidityCharacteristic->setValue(
        humidityValue.c_str()
    );

    if (deviceConnected) {

        if (fabsf(temperature - lastTemperature) >= 0.2f) {

            temperatureCharacteristic->notify();

            lastTemperature = temperature;
        }

        if (fabsf(humidity - lastHumidity) >= 1.0f) {

            humidityCharacteristic->notify();

            lastHumidity = humidity;
        }
    }

    Serial.println("----------- DHT22 -----------");

    Serial.print("Temperature : ");
    Serial.print(temperature, 1);
    Serial.println(" C");

    Serial.print("Humidity    : ");
    Serial.print(humidity, 1);
    Serial.println(" %");
}

// ==========================================
// ULTRASONIC SINGLE READING
// ==========================================

float readOnceCm() {

    digitalWrite(PIN_TRIG, LOW);

    delayMicroseconds(4);

    digitalWrite(PIN_TRIG, HIGH);

    delayMicroseconds(10);

    digitalWrite(PIN_TRIG, LOW);

    unsigned long us = pulseIn(
        PIN_ECHO,
        HIGH,
        ECHO_TIMEOUT_US
    );

    if (us == 0) {

        return -1.0f;
    }

    return us * 0.0343f / 2.0f;
}

// ==========================================
// MEDIAN OF 7 ULTRASONIC READINGS
// ==========================================

float readMedianCm() {

    float values[SAMPLES];

    int n = 0;

    for (int i = 0; i < SAMPLES; i++) {

        float d = readOnceCm();

        if (d >= MIN_VALID_CM && d <= MAX_VALID_CM) {

            values[n++] = d;
        }

        delay(30);
    }

    if (n == 0) {

        return -1.0f;
    }

    // Insertion sort

    for (int i = 1; i < n; i++) {

        float key = values[i];

        int j = i - 1;

        while (j >= 0 && values[j] > key) {

            values[j + 1] = values[j];

            j--;
        }

        values[j + 1] = key;
    }

    return values[n / 2];
}

// ==========================================
// ULTRASONIC TANK LEVEL
// ==========================================

void readUltrasonic() {

    float newDistance = readMedianCm();

    if (newDistance < 0) {

        Serial.println("[HC-SR04] No valid echo");

        return;
    }

    distance = newDistance;

    float percentage =
        ((DIST_EMPTY_CM - distance) /
        (DIST_EMPTY_CM - DIST_FULL_CM)) * 100.0f;

    tankLevel = constrain(
        percentage,
        0.0f,
        100.0f
    );

    String distanceValue = String(distance, 1);
    String tankValue = String(tankLevel, 1);

    distanceCharacteristic->setValue(
        distanceValue.c_str()
    );

    tankLevelCharacteristic->setValue(
        tankValue.c_str()
    );

    if (deviceConnected) {

        if (lastDistance < 0 ||
            fabsf(distance - lastDistance) >= 0.5f) {

            distanceCharacteristic->notify();

            lastDistance = distance;
        }

        if (lastTankLevel < 0 ||
            fabsf(tankLevel - lastTankLevel) >= 1.0f) {

            tankLevelCharacteristic->notify();

            lastTankLevel = tankLevel;
        }
    }

    Serial.println("----------- HC-SR04 -----------");

    Serial.print("Distance : ");
    Serial.print(distance, 1);
    Serial.println(" cm");

    Serial.print("Tank Level : ");
    Serial.print(tankLevel, 1);
    Serial.println(" %");
}

// ==========================================
// SETUP
// ==========================================

void setup() {

    Serial.begin(115200);

    pinMode(PIN_STATUS_LED, OUTPUT);

    // ADC configuration

    analogReadResolution(12);

    analogSetPinAttenuation(PIN_FUEL_ADC, ADC_11db);

    analogSetPinAttenuation(PIN_BATTERY_ADC, ADC_11db);

    Serial.println();

    Serial.println("====================================");

    Serial.println(" VISTEON AUTOMOTIVE SENSOR NODE - VisLive 1");

    Serial.println(" Fuel + Battery + DHT22 + HC-SR04");

    Serial.println("====================================");

    // ======================================
    // DHT22 INITIALIZATION
    // ======================================

    dht.begin();

    Serial.printf("[DHT22] Initialized GPIO=%d\n", DHT_PIN);

    // ======================================
    // HC-SR04 INITIALIZATION
    // ======================================

    pinMode(PIN_TRIG, OUTPUT);

    pinMode(PIN_ECHO, INPUT);

    digitalWrite(PIN_TRIG, LOW);

    Serial.println("[HC-SR04] Initialized");

    // ======================================
    // BLE INITIALIZATION
    // ======================================

    BLEDevice::init(DEVICE_NAME);

    BLEServer *server = BLEDevice::createServer();

    server->setCallbacks(new MyServerCallbacks());

    BLEService *service =
        server->createService(BLEUUID(SERVICE_UUID), 24);

    // Fuel

    fuelCharacteristic =
        service->createCharacteristic(
            FUEL_UUID,
            BLECharacteristic::PROPERTY_READ |
            BLECharacteristic::PROPERTY_NOTIFY
        );

    // Battery percentage

    batteryPercentCharacteristic =
        service->createCharacteristic(
            BATTERY_PERCENT_UUID,
            BLECharacteristic::PROPERTY_READ |
            BLECharacteristic::PROPERTY_NOTIFY
        );

    // Temperature

    temperatureCharacteristic =
        service->createCharacteristic(
            TEMPERATURE_UUID,
            BLECharacteristic::PROPERTY_READ |
            BLECharacteristic::PROPERTY_NOTIFY
        );

    // Humidity

    humidityCharacteristic =
        service->createCharacteristic(
            HUMIDITY_UUID,
            BLECharacteristic::PROPERTY_READ |
            BLECharacteristic::PROPERTY_NOTIFY
        );

    // Distance

    distanceCharacteristic =
        service->createCharacteristic(
            DISTANCE_UUID,
            BLECharacteristic::PROPERTY_READ |
            BLECharacteristic::PROPERTY_NOTIFY
        );

    // Tank level percentage

    tankLevelCharacteristic =
        service->createCharacteristic(
            TANK_LEVEL_UUID,
            BLECharacteristic::PROPERTY_READ |
            BLECharacteristic::PROPERTY_NOTIFY
        );

    // ======================================
    // BLE NOTIFICATION DESCRIPTORS
    // ======================================

    fuelCharacteristic->addDescriptor(new BLE2902());

    batteryPercentCharacteristic->addDescriptor(new BLE2902());

    temperatureCharacteristic->addDescriptor(new BLE2902());

    humidityCharacteristic->addDescriptor(new BLE2902());

    distanceCharacteristic->addDescriptor(new BLE2902());

    tankLevelCharacteristic->addDescriptor(new BLE2902());

    // ======================================
    // INITIAL VALUES
    // ======================================

    fuelCharacteristic->setValue("NA");

    batteryPercentCharacteristic->setValue("NA");

    temperatureCharacteristic->setValue("NA");

    humidityCharacteristic->setValue("NA");

    distanceCharacteristic->setValue("-1.0");

    tankLevelCharacteristic->setValue("-1.0");

    // ======================================
    // START BLE SERVICE
    // ======================================

    service->start();

    BLEAdvertising *advertising =
        BLEDevice::getAdvertising();

    advertising->addServiceUUID(SERVICE_UUID);

    advertising->setScanResponse(true);

    BLEDevice::startAdvertising();

    Serial.println("[BLE] Advertising started");

    Serial.println("[BLE] Device: VisteonSensor");

    Serial.println("[SYSTEM] All sensors ready");
}

// ==========================================
// MAIN LOOP
// ==========================================

void loop() {

    unsigned long currentTime = millis();

    // Status LED

    digitalWrite(
        PIN_STATUS_LED,
        ((currentTime / 500) % 2) ? HIGH : LOW
    );

    // ======================================
    // FUEL SENSOR - EVERY 100 MS
    // ======================================

    if (currentTime - previousFuel >= FUEL_INTERVAL_MS) {

        previousFuel = currentTime;

        float rawFuel = readFuelPercentage();

        filteredFuel =
            (0.05f * rawFuel) + (0.95f * filteredFuel);

        String fuelValue = String(filteredFuel, 1);

        fuelCharacteristic->setValue(fuelValue.c_str());

        if (deviceConnected) {

            if (lastFuel < 0 ||
                fabsf(filteredFuel - lastFuel) >= 0.5f) {

                fuelCharacteristic->notify();

                lastFuel = filteredFuel;
            }
        }

        Serial.print("[FUEL] ");

        Serial.print(filteredFuel, 1);

        Serial.println(" %");
    }

    // ======================================
    // BATTERY - EVERY 1 SECOND
    // ======================================

    if (currentTime - previousBattery >= BATTERY_INTERVAL_MS) {

        previousBattery = currentTime;

        readBattery();
    }

    // ======================================
    // DHT22 - minimum 2.5 seconds between requests
    // ======================================

    if (currentTime - previousDHT >= DHT_INTERVAL_MS) {

        previousDHT = millis();

        readDHT22();
    }

    // ======================================
    // HC-SR04 - EVERY 500 MS
    // ======================================

    if (currentTime - previousUltrasonic >= ULTRASONIC_INTERVAL_MS) {

        previousUltrasonic = currentTime;

        readUltrasonic();
    }

    delay(2);
}
