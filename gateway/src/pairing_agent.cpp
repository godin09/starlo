#include "pairing_agent.h"
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDBusVariant>
#include <QDBusServiceWatcher>
#include <QUuid>
#include <QDebug>

namespace {
const QString agentPath = "/com/visteon/pairing_agent";
const QString adapterPath = "/org/bluez/hci0";
const QString speakerAgentPath = "/com/visteon/speaker_agent";
const QString speakerBusName = "visteon-speaker-pairing";
}
SpeakerPairingAgent::SpeakerPairingAgent(QString bluezOwner, QObject *parent)
    : QObject(parent), owner(bluezOwner) {}
bool SpeakerPairingAgent::fromBluez() {
    if (calledFromDBus() && !owner.isEmpty() && message().service() == owner) return true;
    if (calledFromDBus()) sendErrorReply("org.bluez.Error.Rejected", "Unexpected sender");
    return false;
}
void SpeakerPairingAgent::reject() {
    if (fromBluez()) sendErrorReply("org.bluez.Error.Rejected", "Unsupported speaker pairing or service request");
}
void SpeakerPairingAgent::confirmSelected(const QDBusObjectPath &device) {
    if (!fromBluez()) return;
    if (!registered || selected.isEmpty() || selected != device.path()) {
        sendErrorReply("org.bluez.Error.Rejected", "No selected speaker pairing request");
        return;
    }
    qInfo() << "[Speaker] Explicit Just Works authorization" << device.path();
}
void SpeakerPairingAgent::Release() { if (fromBluez()) { registered = false; clear(); } }
void SpeakerPairingAgent::Cancel() { if (fromBluez()) clear(); }
void SpeakerPairingAgent::RequestConfirmation(const QDBusObjectPath &device, uint passkey) {
    if (passkey > 999999) { reject(); return; }
    confirmSelected(device);
}
void SpeakerPairingAgent::RequestAuthorization(const QDBusObjectPath &device) { confirmSelected(device); }
QString SpeakerPairingAgent::RequestPinCode(const QDBusObjectPath &) { reject(); return {}; }
uint SpeakerPairingAgent::RequestPasskey(const QDBusObjectPath &) { reject(); return 0; }
void SpeakerPairingAgent::DisplayPinCode(const QDBusObjectPath &, const QString &) { reject(); }
void SpeakerPairingAgent::DisplayPasskey(const QDBusObjectPath &, uint, ushort) { reject(); }
// Bonding is separate from authorizing playback; the normal agent handles
// service access only after the user approves the bonded speaker.
void SpeakerPairingAgent::AuthorizeService(const QDBusObjectPath &, const QString &) { reject(); }

PairingAgent::PairingAgent(QString bluezOwner, SpeakerPairTrace &trace, QObject *parent)
    : QObject(parent), bus(QDBusConnection::systemBus()),
      speakerBus(QDBusConnection::connectToBus(QDBusConnection::SystemBus, speakerBusName)),
      owner(bluezOwner), speakerTrace(trace) {
    speakerAgent = new SpeakerPairingAgent(owner, this);
    speakerExported = !owner.isEmpty() && speakerBus.isConnected() &&
        speakerBus.registerObject(speakerAgentPath, speakerAgent, QDBusConnection::ExportAllSlots);
    window.setSingleShot(true);
    confirmation.setSingleShot(true);
    connect(&window, &QTimer::timeout, this, [this]{
        if (speakerMode && !speakerPath.isEmpty() && !pairInFlight) {
            qWarning() << "[Speaker] Bond or supported audio output not confirmed" << speakerPath;
            stop("Speaker bond/audio support not confirmed; retry pairing");
        } else stop("Pairing window expired");
    });
    connect(&confirmation, &QTimer::timeout, this, [this]{ stop("Confirmation expired"); });
    exported = !owner.isEmpty() && bus.registerObject(agentPath, this, QDBusConnection::ExportAllSlots);
    status = exported ? "Starting Bluetooth authorization..." : "Pairing agent unavailable";
    if (exported) QTimer::singleShot(0, this, [this]{ registerPersistent(0); });
    auto *watch = new QDBusServiceWatcher("org.bluez", bus, QDBusServiceWatcher::WatchForOwnerChange, this);
    connect(watch, &QDBusServiceWatcher::serviceOwnerChanged, this,
        [this](const QString &, const QString &, const QString &next) {
            if (next != owner) {
                stop("Bluetooth restarted; restart backend before pairing");
                exported = false; agentReady = false;
            }
        });
}
PairingAgent::~PairingAgent() {
    speakerAgent->clear();
    speakerBus.unregisterObject(speakerAgentPath);
    QDBusConnection::disconnectFromBus(speakerBusName);
}
QJsonObject PairingAgent::snapshot() const {
    return {{"phone_scanning", phoneScanning}, {"phone_pairing", !phonePath.isEmpty()}, {"available", exported && agentReady}, {"active", active}, {"ready", ready},
            {"numeric_requests",numericRequests}, {"code_free_denied",codeFreeRequests},
            {"services_denied",serviceDenials},
            {"pending", waiting}, {"token", token}, {"passkey", passkeyText},
            {"device", devicePath}, {"status", status}, {"speaker_mode", speakerMode},
            {"scanning", scanning && ready}, {"speaker_pairing", speakerMode && pairInFlight}};
}
QDBusMessage PairingAgent::managerCall(const QString &method) const {
    auto m = QDBusMessage::createMethodCall(owner, "/org/bluez", "org.bluez.AgentManager1", method);
    m << QVariant::fromValue(QDBusObjectPath(agentPath));
    if (method == "RegisterAgent") m << QStringLiteral("KeyboardDisplay");
    return m;
}
QDBusMessage PairingAgent::propertyCall(const QString &key, const QVariant &value) const {
    auto m = QDBusMessage::createMethodCall(owner, adapterPath, "org.freedesktop.DBus.Properties", "Set");
    m << QStringLiteral("org.bluez.Adapter1") << key << QVariant::fromValue(QDBusVariant(value));
    return m;
}
void PairingAgent::registerPersistent(int step) {
    if (!exported) return;
    QDBusMessage m;
    switch (step) {
    case 0: m = managerCall("RegisterAgent"); break;
    case 1: m = propertyCall("PairableTimeout", QVariant::fromValue(uint(0))); break;
    case 2: m = managerCall("RequestDefaultAgent"); break;
    case 3: m = propertyCall("Discoverable", false); break;
    case 4: m = propertyCall("Pairable", false); break;
    default:
        agentReady = true;
        status = "Ready to add a phone";
        qInfo() << "[Pairing] Persistent audio authorization agent ready";
        return;
    }
    auto *w = new QDBusPendingCallWatcher(bus.asyncCall(m, 3000), this);
    connect(w, &QDBusPendingCallWatcher::finished, this, [this, step](QDBusPendingCallWatcher *call) {
        QDBusPendingReply<> reply = *call;
        call->deleteLater();
        if (!exported) return;
        if (reply.isError()) {
            agentReady = false;
            status = "Bluetooth agent setup failed; restart backend";
            qWarning() << "[Pairing] Persistent setup failed:" << reply.error().message();
            bus.asyncCall(propertyCall("Pairable", false), 3000);
            bus.asyncCall(propertyCall("Discoverable", false), 3000);
            bus.asyncCall(managerCall("UnregisterAgent"), 3000);
        } else registerPersistent(step + 1);
    });
}
void PairingAgent::begin() {
    if (!exported || !agentReady || active || scanStarting || scanStopping || pairInFlight) return;
    speakerMode = false;
    active = true;
    ready = false;
    attempted = false;
    status = "Opening pairing window...";
    window.start(120000);
    phoneConfirmed=false; phonePath.clear();
    advance(1, ++generation);
}
QDBusMessage PairingAgent::adapterCall(const QString &method) const {
    return QDBusMessage::createMethodCall(owner, adapterPath, "org.bluez.Adapter1", method);
}
QDBusMessage PairingAgent::speakerCall(const QString &method, const QString &path) const {
    return QDBusMessage::createMethodCall(owner, path, "org.bluez.Device1", method);
}
void PairingAgent::beginSpeakerScan() {
    if (!exported || !agentReady || active || scanStarting || scanStopping || pairInFlight) return;
    if (!speakerExported) { status = "Speaker pairing agent unavailable"; return; }
    speakerMode = active = true;
    ready = attempted = false;
    status = "Starting Classic Bluetooth speaker search...";
    window.start(45000);
    scanStarting = true;
    prepareSpeakerScan(0, ++generation);
}
void PairingAgent::prepareSpeakerScan(int step, quint64 gen) {
    if (!active || gen != generation) { scanStarting = false; return; }
    QDBusMessage m;
    if (step == 0) {
        if (speakerAgent->registered) { prepareSpeakerScan(1, gen); return; }
        m = QDBusMessage::createMethodCall(owner, "/org/bluez", "org.bluez.AgentManager1", "RegisterAgent");
        m << QVariant::fromValue(QDBusObjectPath(speakerAgentPath)) << QStringLiteral("NoInputNoOutput");
    } else if (step == 1) {
        m = adapterCall("SetDiscoveryFilter");
        QVariantMap filter;
        filter.insert(QStringLiteral("Transport"), QStringLiteral("bredr"));
        m << filter;
    } else {
        m = adapterCall("StartDiscovery");
    }
    auto *w = new QDBusPendingCallWatcher(speakerBus.asyncCall(m, 5000), this);
    connect(w, &QDBusPendingCallWatcher::finished, this, [this, gen, step](QDBusPendingCallWatcher *call) {
        QDBusPendingReply<> reply = *call;
        call->deleteLater();
        if (step == 0 && !reply.isError()) {
            speakerAgent->registered = true;
            qInfo() << "[Speaker] Dedicated NoInputNoOutput agent registered (not default)";
        }
        if (step == 2 && (!reply.isError() || reply.error().name() == "org.freedesktop.DBus.Error.NoReply"))
            scanning = true;
        if (!active || gen != generation) { scanStarting = false; stopScan(); return; }
        if (reply.isError()) {
            scanStarting = false;
            qWarning() << "[Speaker] Setup failed:" << step << reply.error().name() << reply.error().message();
            stop("Speaker search failed: " + reply.error().name());
            return;
        }
        if (step < 2) { prepareSpeakerScan(step + 1, gen); return; }
        scanStarting = false;
        ready = true;
        status = "Put your speaker in pairing mode, then choose it below";
        qInfo() << "[Speaker] Classic Bluetooth discovery started";
    });
}
void PairingAgent::stopScan() {
    if (!scanning || scanStopping) return;
    scanning = false;
    scanStopping = true;
    auto *w = new QDBusPendingCallWatcher(speakerBus.asyncCall(adapterCall("StopDiscovery"), 5000), this);
    connect(w, &QDBusPendingCallWatcher::finished, this, [this](QDBusPendingCallWatcher *call) {
        QDBusPendingReply<> reply = *call;
        call->deleteLater();
        scanStopping = false;
        if (reply.isError()) qWarning() << "[Speaker] StopDiscovery:" << reply.error().message();
    });
}
void PairingAgent::pairSpeaker(const QString &path) {
    if (!active || !speakerMode || !ready || !scanning || pairInFlight ||
        !speakerAgent->registered || !path.startsWith(adapterPath + "/dev_")) return;
    ready = false;
    speakerPath = path;
    status = "Opening speaker bonding window...";
    window.start(50000);
    const auto gen = generation;
    // The bounded adapter timeout is configured during persistent agent setup.
    auto *opening = new QDBusPendingCallWatcher(bus.asyncCall(propertyCall("Pairable", true), 3000), this);
    connect(opening, &QDBusPendingCallWatcher::finished, this, [this, gen, path](QDBusPendingCallWatcher *call) {
        QDBusPendingReply<> reply = *call;
        call->deleteLater();
        if (!active || gen != generation) return;
        if (reply.isError()) {
            stop("Could not enable speaker bonding: " + reply.error().name());
            return;
        }
        requestSpeakerPair(path, gen);
    });
}
void PairingAgent::requestSpeakerPair(const QString &path, quint64 gen) {
    speakerAgent->select(path);
    status = "Pairing selected speaker...";
    pairInFlight = true;
    // Keep the discovery session until pairing and inventory verification finish.
    // Stopping it here can discard the temporary unbonded device object.
    QElapsedTimer elapsed;
    elapsed.start();
    speakerTrace.begin(path, gen, elapsed);
    auto *w = new QDBusPendingCallWatcher(speakerBus.asyncCall(speakerCall("Pair", path), 45000), this);
    connect(w, &QDBusPendingCallWatcher::finished, this, [this, gen, path, elapsed](QDBusPendingCallWatcher *call) {
        QDBusPendingReply<> reply = *call;
        call->deleteLater();
        qInfo() << "[SpeakerPair]" << gen << elapsed.elapsed() << "ms Pair reply"
                << (reply.isError() ? reply.error().name() : QStringLiteral("success"));
        pairInFlight = false;
        speakerAgent->clear();
        if (!active || gen != generation) return;
        if (reply.isError()) {
            speakerBus.asyncCall(speakerCall("CancelPairing", path), 3000);
            qWarning() << "[Speaker] Pair failed:" << reply.error().name() << reply.error().message();
            stop("Speaker pairing failed: " + reply.error().name());
        } else {
            qInfo() << "[Speaker] Pair reply received; verifying bond and audio capabilities" << path;
            status = "Checking speaker bond and audio support...";
            window.start(15000);
            verifySpeaker(path, gen);
        }
    });
}
void PairingAgent::verifySpeaker(const QString &path, quint64 gen) {
    if (!active || !speakerMode || gen != generation || path != speakerPath) return;
    if (speakerVerification && speakerVerification(path)) {
        qInfo() << "[Speaker] Bond and audio output confirmed" << path;
        stop("Speaker paired; approve it in Audio permissions below");
        return;
    }
    QTimer::singleShot(500, this, [this, path, gen]{ verifySpeaker(path, gen); });
}
void PairingAgent::advance(int step, quint64 gen) {
    if (!active || gen != generation) return;
    QDBusMessage m;
    switch (step) {
    case 1: m = managerCall("RequestDefaultAgent"); break;
    case 2: m = propertyCall("PairableTimeout", QVariant::fromValue(uint(120))); break;
    case 3: m = propertyCall("DiscoverableTimeout", QVariant::fromValue(uint(120))); break;
    case 4: m = propertyCall("Pairable", true); break;
    case 5: m = propertyCall("Discoverable", true); break;
    default:
        ready = true;
        scanStarting = true;
        status = "Searching for nearby phones...";
        preparePhoneScan(0, gen);
        return;
    }
    auto *w = new QDBusPendingCallWatcher(bus.asyncCall(m, 3000), this);
    connect(w, &QDBusPendingCallWatcher::finished, this, [this, step, gen](QDBusPendingCallWatcher *call) {
        QDBusPendingReply<> reply = *call;
        call->deleteLater();
        if (gen != generation || !active) return;
        if (reply.isError()) {
            qWarning() << "[Pairing] Setup failed:" << reply.error().name() << reply.error().message();
            stop("Could not open pairing: " + reply.error().name());
        } else advance(step + 1, gen);
    });
}
void PairingAgent::replyPending(bool accept) {
    if (!waiting) return;
    waiting = false;
    confirmation.stop();
    bus.send(accept ? pending.createReply() : pending.createErrorReply("org.bluez.Error.Rejected", "Pairing not confirmed"));
    pending = QDBusMessage();
    token.clear(); passkeyText.clear(); devicePath.clear();
}
void PairingAgent::stop(const QString &reason) {
    if (!active) return;
    ++generation;
    active = ready = attempted = false;
    window.stop();
    replyPending(false);
    status = reason;
    if (speakerMode) {
        speakerTrace.finish(reason);
        speakerAgent->clear();
        stopScan();
        if (pairInFlight && !speakerPath.isEmpty())
            speakerBus.asyncCall(speakerCall("CancelPairing", speakerPath), 3000);
        if (!speakerPath.isEmpty()) {
            auto *closing = new QDBusPendingCallWatcher(bus.asyncCall(propertyCall("Pairable", false), 3000), this);
            connect(closing, &QDBusPendingCallWatcher::finished, this, [](QDBusPendingCallWatcher *call) {
                QDBusPendingReply<> reply = *call;
                call->deleteLater();
                if (reply.isError()) qWarning() << "[Speaker] Could not close bonding window:" << reply.error().name();
            });
        }
        speakerPath.clear();
        speakerMode = false;
        return;
    }
    stopPhoneScan();
    if (pairInFlight && !phonePath.isEmpty())
        bus.asyncCall(speakerCall("CancelPairing", phonePath), 3000);
    phonePath.clear();
    phoneConfirmed = false;
    // Always set both false, including after partial setup. Adapter timeouts
    // also limit exposure if the process exits unexpectedly.
    for (const auto &m : {propertyCall("Discoverable", false), propertyCall("Pairable", false)}) {
        auto *w = new QDBusPendingCallWatcher(bus.asyncCall(m, 3000), this);
        connect(w, &QDBusPendingCallWatcher::finished, this, [](QDBusPendingCallWatcher *call) {
            QDBusPendingReply<> reply = *call;
            if (reply.isError()) qWarning() << "[Pairing] Close property failed:" << reply.error().message();
            call->deleteLater();
        });
    }
    // Keep the agent registered for approved audio connections.
}
bool PairingAgent::fromBluez() {
    if (calledFromDBus() && message().service() == owner && !owner.isEmpty()) return true;
    if (calledFromDBus()) sendErrorReply("org.bluez.Error.Rejected", "Unexpected sender");
    return false;
}
void PairingAgent::reject() {
    if (fromBluez()) sendErrorReply("org.bluez.Error.Rejected", "Only explicit numeric comparison is enabled");
}
void PairingAgent::RequestConfirmation(const QDBusObjectPath &device, uint passkey) {
    if (!fromBluez()) return;
    ++numericRequests;

    const bool eligibleWindow = !speakerMode && ready &&
        (phonePath.isEmpty() || phonePath == device.path());
    if (!active || !eligibleWindow || attempted || waiting || passkey > 999999 ||
        !device.path().startsWith(adapterPath + "/dev_")) {
        sendErrorReply("org.bluez.Error.Rejected", "No available pairing window");
        return;
    }
    phonePath=device.path();
    window.start(65000);
    stopPhoneScan();
    attempted = true;
    waiting = true;
    pending = message();
    setDelayedReply(true);
    token = QUuid::createUuid().toString(QUuid::WithoutBraces);
    passkeyText = QString("%1").arg(passkey, 6, 10, QLatin1Char('0'));
    devicePath = device.path().section('/', -1).mid(4).replace('_', ':');
    status = "Compare the code on both screens";
    qInfo() << "[Phone] Numeric confirmation requested; timeout 60 seconds";
    confirmation.start(60000);
}
void PairingAgent::decide(const QString &requestToken, bool accept) {
    if (!active || !waiting || requestToken != token || token.isEmpty()) return;
    if (!speakerMode && !phonePath.isEmpty())
        phoneConfirmed = accept;
    replyPending(accept);
    if (!accept) { stop("Pairing rejected"); return; }
    status = "Code confirmed. Finish pairing on the phone.";
    if (!speakerMode && !pairInFlight && !phonePath.isEmpty()) {
        window.start(60000);
        verifyPhone(phonePath,generation);
    }
    // Verify the actual bond before changing roles.
    // Allow BlueZ to finish before the user closes the window or it expires.
}
void PairingAgent::Release() { if (fromBluez()) { agentReady = false; stop("Pairing agent released"); status = "Agent released; restart backend"; } }
void PairingAgent::Cancel() { if (fromBluez()) stop("Pairing cancelled by Bluetooth"); }
QString PairingAgent::RequestPinCode(const QDBusObjectPath &) { reject(); return {}; }
uint PairingAgent::RequestPasskey(const QDBusObjectPath &) { reject(); return 0; }
void PairingAgent::DisplayPinCode(const QDBusObjectPath &, const QString &) { reject(); }
void PairingAgent::DisplayPasskey(const QDBusObjectPath &, uint, ushort) { reject(); }
void PairingAgent::RequestAuthorization(const QDBusObjectPath &) {
    if (!fromBluez()) return;
    // Agent1.RequestAuthorization requests a new Just Works pairing.
    // Existing profiles go through AuthorizeService. Speaker setup has its own agent.
    ++codeFreeRequests;
    qWarning() << "[Phone] Rejected code-free pairing";
    sendErrorReply("org.bluez.Error.Rejected", "Use explicit numeric phone confirmation or Add speaker");
}
void PairingAgent::AuthorizeService(const QDBusObjectPath &device, const QString &uuid) {
    if (!fromBluez()) return;
    if (agentReady && audioPolicy && audioPolicy(device.path(), uuid)) {
        qInfo() << "[Audio] Approved Bluetooth service" << uuid;
        return;
    }
    ++serviceDenials;
    qWarning() << "[Audio] Bluetooth service denied" << uuid;
    sendErrorReply("org.bluez.Error.Rejected", "Audio device or service not approved");
}

void PairingAgent::preparePhoneScan(int step, quint64 gen) {
    if (!active || speakerMode || gen != generation) {
        scanStarting = false;
        return;
    }

    QDBusMessage m;

    if (step == 0) {
        m = adapterCall("SetDiscoveryFilter");
        QVariantMap filter;
        filter.insert(QStringLiteral("Transport"),
                      QStringLiteral("bredr"));
        m << filter;
    } else {
        m = adapterCall("StartDiscovery");
    }

    auto *w = new QDBusPendingCallWatcher(
        bus.asyncCall(m, 5000), this);

    connect(w, &QDBusPendingCallWatcher::finished,
            this, [this, step, gen](QDBusPendingCallWatcher *call) {
        QDBusPendingReply<> reply = *call;
        call->deleteLater();

        if (step == 1 &&
            (!reply.isError() ||
             reply.error().name() ==
                 "org.freedesktop.DBus.Error.NoReply")) {
            phoneScanning = true;
        }

        if (!active || gen != generation) {
            scanStarting = false;
            stopPhoneScan();
            return;
        }

        if (attempted) {scanStarting=false; stopPhoneScan(); return;}
        if (reply.isError()) {
            scanStarting = false;
            qWarning() << "[Phone] Discovery failed:"
                       << reply.error().name()
                       << reply.error().message();
            // Incoming numeric comparison still works when local discovery is busy.
            stopPhoneScan();
            status = "Select Visteon-Cluster in phone Bluetooth settings";
            return;
        }

        if (step == 0) {
            preparePhoneScan(1, gen);
            return;
        }

        scanStarting = false;
        ready = true;
        status = "Keep phone Bluetooth settings open; select your phone below";
        qInfo() << "[Phone] Classic Bluetooth discovery started";
    });
}

void PairingAgent::stopPhoneScan() {
    if (!phoneScanning || scanStopping) return;

    phoneScanning = false;
    scanStopping = true;

    auto *w = new QDBusPendingCallWatcher(
        bus.asyncCall(adapterCall("StopDiscovery"), 5000),
        this);

    connect(w, &QDBusPendingCallWatcher::finished,
            this, [this](QDBusPendingCallWatcher *call) {
        QDBusPendingReply<> reply = *call;
        call->deleteLater();

        scanStopping = false;

        if (reply.isError())
            qWarning() << "[Phone] StopDiscovery:"
                       << reply.error().message();
        else
            qInfo() << "[Phone] Discovery stopped";
    });
}

void PairingAgent::pairPhone(const QString &path) {
    if (!active || speakerMode || !ready ||
        !phoneScanning || pairInFlight ||
        attempted || waiting || !phonePath.isEmpty() ||
        !path.startsWith(adapterPath + "/dev_"))
        return;

    phonePath = path;
    phoneConfirmed = false;
    pairInFlight = true;

    stopPhoneScan();
    status = "Pairing selected phone...";
    window.start(120000);

    const auto gen = generation;

    qInfo() << "[Phone] Pair requested" << path;

    auto *w = new QDBusPendingCallWatcher(
        bus.asyncCall(speakerCall("Pair", path), 110000),
        this);

    connect(w, &QDBusPendingCallWatcher::finished,
            this, [this, gen, path](QDBusPendingCallWatcher *call) {
        QDBusPendingReply<> reply = *call;
        call->deleteLater();

        pairInFlight = false;

        if (!active || gen != generation)
            return;

        if (reply.isError()) {
            bus.asyncCall(
                speakerCall("CancelPairing", path), 3000);

            qWarning() << "[Phone] Pair failed:"
                       << reply.error().name()
                       << reply.error().message();

            stop("Phone pairing failed: " +
                 reply.error().name());
            return;
        }

        if (!phoneConfirmed) {
            stop("Numeric confirmation not completed");
            return;
        }

        status = "Verifying phone bond...";
        window.start(15000);

        verifyPhone(path, gen);
    });
}

void PairingAgent::verifyPhone(
    const QString &path, quint64 gen) {

    if (!active || speakerMode ||
        gen != generation || path != phonePath)
        return;

    if (phoneConfirmed && activatePhone && activatePhone(path)) {

        qInfo() << "[Phone] Bond confirmed" << path;

        stop("Phone paired for calls, music and navigation");
        return;
    }

    QTimer::singleShot(500, this, [this, path, gen] {
        verifyPhone(path, gen);
    });
}

