"""Desktop preview of the cockpit UI (no Qt Creator, Pi or phone needed).

    run-preview.cmd            (Windows, double-click or run in PowerShell)
    python preview.py          (any OS with PySide6 installed)

Pretend services live in Fakes.qml. Ctrl+Q closes, Ctrl+D toggles dark mode.
"""
import pathlib, sys
from PySide6.QtGui import QGuiApplication
from PySide6.QtCore import QUrl
from PySide6.QtQml import QQmlApplicationEngine, QQmlComponent

HERE = pathlib.Path(__file__).resolve().parent


def main():
    urls = [p.as_uri() for p in sorted((HERE.parent / "sample-covers").glob("cover*.jpg"))]
    app = QGuiApplication(sys.argv)
    app.setOrganizationName("Tier1Automotive")
    app.setApplicationName("VisteonCockpitPreview")
    engine = QQmlApplicationEngine()
    ctx = engine.rootContext()
    ctx.setContextProperty("previewCovers", urls)
    fakes_component = QQmlComponent(engine, QUrl((HERE / "Fakes.qml").as_uri()))
    fakes = fakes_component.create()
    if fakes is None:
        sys.exit("Fakes.qml failed: " + fakes_component.errorString())
    for name in ("skipIntro", "nativeMapEnabled", "navigationTestEnabled", "clusterController", "offlinePanel",
                 "systemPower", "startupAudio", "contactBook", "uiSettings"):
        ctx.setContextProperty(name, fakes.property(name))
    if "--intro" in sys.argv:ctx.setContextProperty("skipIntro",False)
    engine.load((HERE.parent.parent / "ui" / "qml" / "main.qml").as_uri())
    if not engine.rootObjects():
        sys.exit("Preview failed to load; see the messages above.")
    if "--test" in sys.argv:
        from PySide6.QtCore import QTimer
        QTimer.singleShot(900,app.quit)
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
