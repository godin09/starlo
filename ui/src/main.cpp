#include <QGuiApplication>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickWindow>
#include <QSurfaceFormat>
#include <QFontDatabase>
#include <QFont>
#include <QCursor>
#include "system_power.h"
#include "panel_bridge.h"
#include "contact_book.h"
#include "cluster_controller.h"
#include "startup_audio_controller.h"


#include <QSettings>
#include <QSaveFile>
#include <QTextStream>
#include "search.h"
#include "ui_settings.h"
#include <QUrl>
#include <QTimer>
class MapCamera final : public QObject {
    Q_OBJECT
public:
    Q_INVOKABLE QVariantList cityFind(QString query,double lat,double lon) const {
        static const auto rows=City::load(QCoreApplication::applicationDirPath()+"/../places.json");
        return City::find(rows,query,lat,lon);
    }
    Q_INVOKABLE bool preferred() const {
        return QSettings().value("map3d/perspective",true).toBool();
    }
    Q_INVOKABLE void choose(bool enabled) {
        QSettings().setValue("map3d/perspective",enabled);
    }
    Q_INVOKABLE void report(int tilt) {
        QSaveFile f(QCoreApplication::applicationDirPath()+"/../map-ready");
        if(f.open(QIODevice::WriteOnly)){
            f.write(QByteArray::number(QCoreApplication::applicationPid())+" "+QByteArray::number(tilt)+"\n");
            f.commit();
        }
    }
};

int main(int argc, char *argv[]) {
    // Lock format to 60 FPS V-Sync
    QSurfaceFormat format;
    format.setSwapInterval(1); // Enable VSync
    format.setRenderableType(QSurfaceFormat::OpenGLES);
    QSurfaceFormat::setDefaultFormat(format);

    QGuiApplication app(argc, argv);
    app.setApplicationName("VisteonDigitalCockpit");
    app.setOrganizationName("Tier1Automotive");

    // Register bundled fonts so text always renders cleanly even on minimal rootfs
    const char *bundledFonts[] = {
        ":/fonts/DejaVuSans.ttf",
        ":/fonts/DejaVuSans-Bold.ttf",
        ":/fonts/DejaVuSansMono.ttf",
        ":/fonts/DejaVuSansMono-Bold.ttf"
    };
    for (const char *fontPath : bundledFonts) {
        QFontDatabase::addApplicationFont(QString::fromLatin1(fontPath));
    }
    app.setFont(QFont("DejaVu Sans"));

#ifdef RPI4_EMBEDDED
    // Hide mouse cursor on embedded touchscreen / EGLFS
    if (QGuiApplication::platformName() == QStringLiteral("eglfs"))
        QGuiApplication::setOverrideCursor(QCursor(Qt::BlankCursor));
#endif

    StartupAudioController startupAudio;
    SystemPower systemPower;
    ContactBook contactBook;

    PanelBridge panel;
    MapCamera camera;
    UiSettings uiSettings;
    QQmlApplicationEngine engine;
    engine.rootContext()->setContextProperty("uiSettings", &uiSettings);
    engine.rootContext()->setContextProperty("luxeStyles", QUrl::fromLocalFile(QCoreApplication::applicationDirPath()+"/../style.json").toString() + "," + QUrl::fromLocalFile(QCoreApplication::applicationDirPath()+"/../night.json").toString());
    engine.rootContext()->setContextProperty("cockpitCamera", &camera);
    engine.rootContext()->setContextProperty("offlinePanel", &panel);
    engine.rootContext()->setContextProperty("contactBook", &contactBook);
    engine.rootContext()->setContextProperty("systemPower", &systemPower);
    ClusterController controller;
    engine.rootContext()->setContextProperty("clusterController", &controller);
    engine.rootContext()->setContextProperty("startupAudio", &startupAudio);
    engine.rootContext()->setContextProperty("skipIntro", qEnvironmentVariableIntValue("VISTEON_SKIP_INTRO") == 1);
    engine.rootContext()->setContextProperty("nativeMapEnabled", qEnvironmentVariableIntValue("VISTEON_NATIVE_MAP") == 1);

    engine.rootContext()->setContextProperty("navigationTestEnabled", qEnvironmentVariableIntValue("VISTEON_NAV_TEST") == 1);

    const QUrl url(QStringLiteral("qrc:/qml/main.qml"));
    QObject::connect(&engine, &QQmlApplicationEngine::objectCreated,
                     &app, [url](QObject *obj, const QUrl &objUrl) {
        if (!obj && url == objUrl)
            QCoreApplication::exit(-1);
    }, Qt::QueuedConnection);

    engine.load(url);
    if (engine.rootObjects().isEmpty()) {
        return -1;
    }

    // Record once, from the GUI thread, after the first rendered frame.
    if (auto *window=qobject_cast<QQuickWindow*>(engine.rootObjects().first())) {
        QObject::connect(window,&QQuickWindow::frameSwapped,&app,[] {
            QFile uptime("/proc/uptime");
            if (!uptime.open(QIODevice::ReadOnly)) return;
            QSaveFile mark(QCoreApplication::applicationDirPath()+"/../first-frame");
            if (mark.open(QIODevice::WriteOnly)) {
                mark.write(QByteArray::number(QCoreApplication::applicationPid())+" "+
                           uptime.readLine().split(' ').first()+"\n");
                mark.commit();
            }
        },Qt::ConnectionType(Qt::QueuedConnection | Qt::SingleShotConnection));
    }
    QTimer health;
    QObject::connect(&health, &QTimer::timeout, &controller, [&controller,&health]{
        if (!controller.backendConnected()) return;
        QSaveFile f(QCoreApplication::applicationDirPath()+"/../backend-ready");
        if(f.open(QIODevice::WriteOnly)) {
            f.write(QByteArray::number(QCoreApplication::applicationPid())+"\n");
            if(f.commit()) health.stop();
        }
    });
    health.start(1000);
    return app.exec();
}

#include "main.moc"
