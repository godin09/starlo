cmake_minimum_required(VERSION 3.16)

project(visteon_backend LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_AUTOMOC ON)

find_package(Qt6 REQUIRED COMPONENTS
    Core
    Network
    SerialPort
    Gui
    WebSockets
    DBus
)

add_executable(visteon_backend
    src/classic_sync.h
    src/ble_sensor_telemetry.h
    src/main.cpp
    src/ble_gateway.cpp
    src/ble_gateway.h
    src/pairing_agent.cpp
    src/telephony_manager.cpp
    src/pairing_agent.h
    src/audio_connection_manager.h
)

target_link_libraries(visteon_backend PRIVATE
    Qt6::Gui
    Qt6::Core
    Qt6::Network
    Qt6::SerialPort
    Qt6::WebSockets
    Qt6::DBus
)

install(TARGETS visteon_backend
    RUNTIME DESTINATION bin
)

# Native BlueZ BLE advertising verification
add_executable(ble_advertising_probe
    src/ble_advertising_probe.cpp
)

target_link_libraries(ble_advertising_probe PRIVATE
    Qt6::Core
    Qt6::DBus
)

# Custom native BLE GATT registration probe
add_executable(ble_gatt_probe
    src/ble_gatt_probe.cpp
)

target_link_libraries(ble_gatt_probe PRIVATE
    Qt6::Core
    Qt6::DBus
)

# BLE navigation schema validation tests
add_executable(ble_schema_test
    src/ble_schema_test.cpp
)

target_link_libraries(ble_schema_test PRIVATE
    Qt6::Core
)

add_executable(ble_state_test src/ble_state_test.cpp)
target_link_libraries(ble_state_test PRIVATE Qt6::Core)

# Local Bluetooth selection policy tests (synthetic devices only).
add_executable(bluetooth_manager_test src/bluetooth_manager_test.cpp)
target_link_libraries(bluetooth_manager_test PRIVATE Qt6::Core)

add_executable(telephony_state_test src/telephony_state_test.cpp)
target_link_libraries(telephony_state_test PRIVATE Qt6::Core)

add_executable(esp_sensor_check src/esp_sensor_check.cpp)
target_link_libraries(esp_sensor_check PRIVATE Qt6::Core Qt6::WebSockets)

add_executable(sync_test src/sync_test.cpp)
target_link_libraries(sync_test PRIVATE Qt6::Core)
