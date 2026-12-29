cmake_minimum_required(VERSION 3.16)
project(cluster_ui VERSION 1.0.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_AUTOMOC ON)
set(CMAKE_AUTORCC ON)
set(CMAKE_AUTOUIC ON)

find_package(Qt6 REQUIRED COMPONENTS Core Gui Qml Quick WebSockets DBus Concurrent)

set(SOURCES
    src/contact_book.h
    src/main.cpp
    src/panel_bridge.h
    src/ui_settings.h
    src/match.h
    src/forms.h
    src/intents.h
    src/variant.h
    src/system_power.h
    src/startup_audio_controller.h
    src/cluster_controller.h
    src/cluster_controller.cpp
    src/websocket_client.h
    src/websocket_client.cpp
)

set(RESOURCES
    qml.qrc
)

add_executable(cluster_ui ${SOURCES} ${RESOURCES})

target_link_libraries(cluster_ui PRIVATE
    Qt6::Core
    Qt6::Gui
    Qt6::Qml
    Qt6::Quick
    Qt6::DBus
    Qt6::Concurrent
    Qt6::WebSockets
)

# Deployment flags for embedded Linux (Raspberry Pi 4)
if(UNIX AND NOT APPLE)
    target_compile_definitions(cluster_ui PRIVATE RPI4_EMBEDDED)
endif()
