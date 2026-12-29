#pragma once
#include <QtCore>
#include <QScopeGuard>
#include <QtDBus>
#include <QtConcurrent/QtConcurrentRun>
#include <algorithm>

class ContactBook : public QObject {
    Q_OBJECT
    Q_PROPERTY(QVariantList entries READ entries NOTIFY changed)
    Q_PROPERTY(QString status READ status NOTIFY changed)
public:
    QVariantList entries() const { return rows; }
    QString status() const { return message; }
    Q_INVOKABLE void load(const QString &target) {
        const int id = ++generation;
        rows.clear();
        message.clear();
        static const QRegularExpression device("dev_((?:[0-9A-Fa-f]{2}_){5}[0-9A-Fa-f]{2})$");
        auto match = device.match(target);
        if (!match.hasMatch()) { emit changed(); return; }
        message = QStringLiteral("Loading contacts…");
        emit changed();
        auto *watch = new QFutureWatcher<Result>(this);
        connect(watch, &QFutureWatcher<Result>::finished, this, [this, watch, id] {
            const Result result = watch->result();
            watch->deleteLater();
            if (generation != id) return;
            rows = result.rows;
            message = result.message;
            emit changed();
        });
        watch->setFuture(QtConcurrent::run(&ContactBook::fetch, match.captured(1).replace('_', ':')));
    }
signals:
    void changed();
private:
    struct Result { QVariantList rows; QString message; };
    static Result fetch(QString address) {
        const QString cachePath = qEnvironmentVariable("XDG_RUNTIME_DIR", "/run/user/1000") + "/visteon-pbap/phonebook.json";
        QFile cacheFile(cachePath);
        if (cacheFile.open(QIODevice::ReadOnly)) {
            const auto doc = QJsonDocument::fromJson(cacheFile.readAll()).object();
            if (doc.value("mac").toString().compare(address, Qt::CaseInsensitive) == 0) {
                Result cached;
                const QRegularExpression np("^\\+?[0-9]{1,15}$");
                for (const auto &v : doc.value("contact_list").toArray()) {
                    const auto o = v.toObject();
                    const auto nm = o.value("name").toString().trimmed();
                    auto num = o.value("number").toString().trimmed();
                    num.remove(QRegularExpression("[ ()\\-.]"));
                    if (!nm.isEmpty() && np.match(num).hasMatch())
                        cached.rows.append(QVariantMap{{"name", nm}, {"number", num}});
                }
                if (!cached.rows.isEmpty()) return cached;
            }
        }
        QTemporaryDir dir;
        if (!dir.isValid()) return {{}, "Phonebook storage unavailable"};
        const QString file = dir.filePath("contacts.vcf");
        const auto bus = QDBusConnection::sessionBus();
        auto call = [&](QString path, QString iface, QString method, QVariantList args) {
            auto m = QDBusMessage::createMethodCall("org.bluez.obex", path, iface, method);
            m.setArguments(args);
            return bus.call(m, QDBus::Block, 15000);
        };
        const QString root = "/org/bluez/obex", client = "org.bluez.obex.Client1", book = "org.bluez.obex.PhonebookAccess1";
        QDBusReply<QDBusObjectPath> session = call(root, client, "CreateSession", {address, QVariantMap{{"Target","pbap"}}});
        if (!session.isValid()) return {{}, "Phonebook unavailable. Allow contact sharing on the phone and refresh."};
        const auto sess = session.value();
        auto cleanup = qScopeGuard([&] { call(root, client, "RemoveSession", {QVariant::fromValue(sess)}); });
        if (call(sess.path(), book, "Select", {"int","pb"}).type() == QDBusMessage::ErrorMessage)
            return {{}, "Phone denied phonebook access"};
        auto pull = call(sess.path(), book, "PullAll", {file, QVariantMap{{"Format","vcard30"}}});
        if (pull.type() != QDBusMessage::ReplyMessage || pull.arguments().isEmpty())
            return {{}, "Phonebook request failed"};
        const auto transfer = qvariant_cast<QDBusObjectPath>(pull.arguments().first()).path();
        if (transfer.isEmpty()) return {{}, "Invalid phonebook transfer"};
        QElapsedTimer timer;
        timer.start();
        for (;;) {
            QDBusReply<QDBusVariant> status = call(transfer, "org.freedesktop.DBus.Properties", "Get", {"org.bluez.obex.Transfer1","Status"});
            if (!status.isValid()) return {{}, "Phonebook transfer interrupted"};
            const auto value = status.value().variant().toString();
            if (value == "complete") break;
            if (value == "error" || timer.elapsed() >= 45000) return {{}, "Phonebook transfer failed. Tap Refresh."};
            QThread::msleep(200);
        }
        QFile input(file);
        if (!input.open(QIODevice::ReadOnly) || input.size() > 16*1024*1024) return {{}, "Unable to read phonebook"};
        QString text = QString::fromUtf8(input.readAll());
        text.replace("\r\n","\n");
        text.remove(QRegularExpression("\\n[ \\t]"));
        Result result;
        QString name;
        QStringList numbers;
        const QRegularExpression numberPattern("^\\+?[0-9]{1,15}$");
        for (const auto &line : text.split('\n')) {
            const auto colon = line.indexOf(':');
            if (colon < 0) continue;
            const QString key = line.left(colon).section(';',0,0).section('.',-1).toUpper();
            auto value = line.mid(colon+1).trimmed();
            if (key == "BEGIN") { name.clear(); numbers.clear(); }
            if (key == "FN") name = value.replace("\\,",",").replace("\\;",";").replace("\\\\","\\");
            if (key == "TEL") {
                value.remove(QRegularExpression("[ ()\\-.]"));
                if (numberPattern.match(value).hasMatch() && !numbers.contains(value)) numbers.append(value);
            }
            if (key == "END" && !name.isEmpty())
                for (const auto &n : numbers) result.rows.append(QVariantMap{{"name",name},{"number",n}});
        }
        std::stable_sort(result.rows.begin(), result.rows.end(), [](const QVariant &a, const QVariant &b) {
            return a.toMap().value("name").toString().localeAwareCompare(b.toMap().value("name").toString()) < 0;
        });
        if (result.rows.isEmpty()) result.message = "No named contacts with dialable numbers";
        return result;
    }
    QVariantList rows;
    QString message;
    int generation = 0;
};
