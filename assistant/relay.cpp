#include <QtCore/QtCore>
#include <QtDBus/QtDBus>
#include <QLocalServer>
#include <QLocalSocket>
#include <QWebSocket>
#include <unistd.h>
#include <sys/stat.h>
#include <openssl/evp.h>
#include <openssl/rand.h>
#include <memory>
static QByteArray secret;
static QByteArray cryptFrame(bool enc,QByteArray aad,QByteArray data,bool *ok=nullptr){
    if(ok)*ok=false;
    if(secret.size()!=16||(!enc && data.size()<28))return {};
    QByteArray iv(12,0),mac(16,0);
    if(enc){if(RAND_bytes(reinterpret_cast<unsigned char*>(iv.data()),12)!=1)return {};}
    else{iv=data.left(12);mac=data.right(16);data=data.mid(12,data.size()-28);}
    auto bytes=[](QByteArray &b){return reinterpret_cast<unsigned char*>(b.data());};
    std::unique_ptr<EVP_CIPHER_CTX,decltype(&EVP_CIPHER_CTX_free)> ctx(EVP_CIPHER_CTX_new(),EVP_CIPHER_CTX_free);
    auto *c=ctx.get();
    int n=0,m=0;
    QByteArray out(data.size()+16,0);
    if(!c||EVP_CipherInit_ex(c,EVP_aes_128_gcm(),nullptr,bytes(secret),bytes(iv),enc)!=1||
       EVP_CipherUpdate(c,nullptr,&m,bytes(aad),aad.size())!=1||
       EVP_CipherUpdate(c,bytes(out),&n,bytes(data),data.size())!=1)return {};
    if(!enc && EVP_CIPHER_CTX_ctrl(c,EVP_CTRL_GCM_SET_TAG,16,mac.data())!=1)return {};
    if(EVP_CipherFinal_ex(c,bytes(out)+n,&m)!=1)return {};
    out.resize(n+m);
    if(enc && EVP_CIPHER_CTX_ctrl(c,EVP_CTRL_GCM_GET_TAG,16,mac.data())!=1)return {};
    if(ok)*ok=true;
    return enc?iv+out+mac:out;
}
using Interfaces = QMap<QString,QVariantMap>;
using Objects = QMap<QDBusObjectPath, Interfaces>;
Q_DECLARE_METATYPE(Interfaces)
Q_DECLARE_METATYPE(Objects)
static const QString root="/com/visteon/nova", svc=root+"/service0", chr=svc+"/char0";
static const QString suffix="-9b3d-4fa2-8c1e-6d5b02a10001";
static const QStringList flags={"read","write"};
class Manager: public QObject {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface","org.freedesktop.DBus.ObjectManager")
public slots:
    Objects GetManagedObjects(){
        Objects out;
        out[QDBusObjectPath(svc)]["org.bluez.GattService1"]={{"UUID","7f510032"+suffix},{"Primary",true}};
        out[QDBusObjectPath(chr)]["org.bluez.GattCharacteristic1"]={{"UUID","7f510033"+suffix},
            {"Service",QVariant::fromValue(QDBusObjectPath(svc))},{"Flags",flags}};
        return out;
    }
};
class Service: public QObject {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface","org.bluez.GattService1")
    Q_PROPERTY(QString UUID READ uuid)
    Q_PROPERTY(bool Primary READ primary)
public:
    QString uuid()const{return "7f510032"+suffix;}
    bool primary()const{return true;}
};
class Relay: public QObject, protected QDBusContext {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface","org.bluez.GattCharacteristic1")
    Q_PROPERTY(QString UUID READ uuid)
    Q_PROPERTY(QDBusObjectPath Service READ service)
    Q_PROPERTY(QStringList Flags READ properties)
public:
    QString uuid()const{return "7f510033"+suffix;}
    QDBusObjectPath service()const{return QDBusObjectPath(svc);}
    QStringList properties()const{return flags;}
    QString owner,peer;
    QElapsedTimer fresh,seen,age;
    QPointer<QLocalSocket> client;
    QByteArray tag,packet,parts,challenge,hello;
    int next=0,total=0;
    QString reportPath,stage;
    void report(QString state){
        if(reportPath.isEmpty()||stage==state)return;
        QSaveFile f(reportPath);
        if(f.open(QIODevice::WriteOnly)){
            f.write(state.toLatin1()+"\n");
            if(f.commit())stage=state;
        }
    }
    QString bluePath(const QVariantMap &opts){
        const auto device=opts.value("device");
        if(device.metaType().id()==QMetaType::QString)return device.toString();
        return qdbus_cast<QDBusObjectPath>(device).path();
    }
    QString boundAddress,sessionPath;
    bool proving=false,verifiedSession=false;
    QElapsedTimer proofAge;
    void resetLink(){
        finish();hello.clear();challenge.clear();seen.invalidate();
        sessionPath.clear();proving=verifiedSession=false;
    }
    bool current()const{
        return !peer.isEmpty() && fresh.isValid() && fresh.elapsed()<3000;
    }
    bool sessionLive()const{
        return current() && verifiedSession && seen.isValid() && seen.elapsed()<22000;
    }
    bool beginProof(const QString &path,const QByteArray &nonce){
        static const QRegularExpression device("^/org/bluez/hci0/dev_[a-fA-F0-9]{2}(_[a-fA-F0-9]{2}){5}$");
        if(!current() || !device.match(path).hasMatch() || nonce.size()!=16)return false;
        if((sessionLive() || (proving && proofAge.elapsed()<10000)) && sessionPath!=path)return false;
        if(path==sessionPath && nonce==challenge && (sessionLive() || (proving && proofAge.elapsed()<10000)))return true;
        resetLink();
        sessionPath=path;challenge=nonce;
        hello=cryptFrame(true,"nova23:q"+challenge,"{}");
        QByteArray random(8,0);
        if(hello.isEmpty() || RAND_bytes(reinterpret_cast<unsigned char*>(random.data()),8)!=1){resetLink();return false;}
        tag=random.toHex();
        const auto ping=QJsonDocument(QJsonObject{{"op","ping"},{"id",QString::fromLatin1(tag)}}).toJson(QJsonDocument::Compact);
        packet=cryptFrame(true,"nova23:q"+challenge,ping);
        if(packet.isEmpty()){resetLink();return false;}
        proving=true;proofAge.start();age.start();report("VERIFYING_PHONE");return true;
    }
    QString pendingPath;
    QByteArray pendingHello;
    QElapsedTimer arrival;
    void finish(QByteArray result={}){
        packet.clear();tag.clear();parts.clear();next=total=0;
        if(client){
            auto *s=client.data();client.clear();
            s->write(result+'\n');s->disconnectFromServer();
        }
    }
    void selectPeer(QString path){
        if(peer!=path){resetLink();peer=path;}
        fresh.start();
        if(!path.isEmpty() && !pendingPath.isEmpty() && arrival.isValid() && arrival.elapsed()<2500){
            auto v=pendingHello;auto source=pendingPath;pendingHello.clear();pendingPath.clear();ingest(source,v);
        }
        if(!path.isEmpty() && stage=="WAIT_HEARTBEAT") report("WAIT_PHONE");
    }
    void update(const QString &text){
        auto d=QJsonDocument::fromJson(text.toUtf8()).object();
        auto b=d["bluetooth"].toObject();
        auto ms=QDateTime::currentMSecsSinceEpoch()-d["timestamp_ms"].toDouble(-1);
        QString addr=b["selected"].toString().toUpper();
        static const QRegularExpression mac("^([A-F0-9]{2}:){5}[A-F0-9]{2}$");
        if(!boundAddress.isEmpty() && (addr!=boundAddress || !d["ble"].toObject()["connected"].toBool())){
            selectPeer({});report("WAIT_BOUND_PHONE");return;
        }
        if(ms>=-500 && ms<2000 && b["available"].toBool() && mac.match(addr).hasMatch()){
            for(auto item:b["devices"].toArray()){
                auto x=item.toObject();
                if(x["address"].toString().toUpper()==addr && x["connected"].toBool()
                    && x["eligible"].toBool(true) && x["selected"].toBool(true)){
                    selectPeer("/org/bluez/hci0/dev_"+addr.replace(':','_'));return;
                }
            }
        }
        selectPeer({});
    }
    bool valid(const QString &path)const{
        return current() && path==sessionPath && (sessionLive() || (proving && proofAge.elapsed()<10000));
    }
    bool begin(QString q){
        if(hello.isEmpty()||!sessionLive()||!seen.isValid()||seen.elapsed()>5000||!packet.isEmpty())return false;
        tag=QUuid::createUuid().toRfc4122().toHex().right(16);
        packet=QJsonDocument(QJsonObject{{"id",QString::fromLatin1(tag)},{"op",QString(q.isEmpty()?"ping":"ask")},{"q",q}}).toJson(QJsonDocument::Compact);
        packet=cryptFrame(true,"nova23:q"+challenge,packet);
        if(packet.isEmpty()){finish();return false;}
        age.start();
        if(packet.size()>490){finish();return false;}
        return true;
    }
    QByteArray read(const QString &path,uint off){
        if(!valid(path)){
            report(path.isEmpty()?"READ_NO_PATH":peer.isEmpty()?"READ_NO_SELECTION":"READ_PEER_MISMATCH");
            return {};
        }
        if(hello.isEmpty()) {report("NO_CHALLENGE");return {};}
        if(proving)report("PING_SENT");
        seen.start();
        return !packet.isEmpty() && age.elapsed()<18000 ? packet.mid(off):hello.mid(off);
    }
    void ingest(const QString &path,const QByteArray &v){
        if(v.size()==17 && v[0]=='!' && current()){
            if(!beginProof(path,v.mid(1)))report("PROOF_DENIED");
            return;
        }
        if(!valid(path)){
            if(peer.isEmpty() && path.startsWith("/org/bluez/hci0/dev_") && v.size()==17 && v[0]=='!'){
                pendingPath=path;pendingHello=v;arrival.start();
            }
            report(path.isEmpty()?"WRITE_NO_PATH":peer.isEmpty()?"WRITE_NO_SELECTION":"WRITE_PEER_MISMATCH");
            return;
        }
        if(!valid(path)||packet.isEmpty()||age.elapsed()>=18000||v.size()<18||v.size()>498||!v.startsWith(tag))return;
        int seq=quint8(v[16]),n=quint8(v[17]);
        if(seq!=next||seq>=n||n>16||(seq && n!=total))return;
        total=n;parts+=v.mid(18);
        if(parts.size()>1628){finish();return;}
        if(++next==total){
            bool verified=false;
            auto plain=cryptFrame(false,"nova23:a:"+tag+challenge,parts,&verified);
            if(proving){
                if(!verified || plain!="pong"){resetLink();report("PROOF_FAILED");return;}
                finish();proving=false;verifiedSession=true;seen.start();report("PHONE_VERIFIED");return;
            }
            if(verified)seen.start();
            report(verified?"REPLY_AUTHENTICATED":"REPLY_AUTH_FAILED");
            finish(QString::fromUtf8(plain).simplified().left(400).toUtf8());
        }
    }
    void acceptClient(QLocalSocket *s){
        connect(s,&QLocalSocket::disconnected,s,&QObject::deleteLater);
        if(client || !sessionLive()){s->disconnectFromServer();return;}
        client=s;age.start();s->setReadBufferSize(1024);
        connect(s,&QLocalSocket::disconnected,this,[this,s]{if(client==s){client.clear();finish();}});
        auto receive=[this,s]{
            if(client!=s||!packet.isEmpty())return;
            if(s->bytesAvailable()>990){finish();return;}
            if(s->canReadLine()&&!begin(QString::fromUtf8(s->readLine()).trimmed()))finish();
        };
        connect(s,&QLocalSocket::readyRead,this,receive);receive();
    }
public slots:
    QByteArray ReadValue(const QVariantMap &opts){
        if(!calledFromDBus()||message().service()!=owner){report("READ_SENDER");return {};}
        return read(bluePath(opts),opts.value("offset").toUInt());
    }
    void WriteValue(const QByteArray &v,const QVariantMap &opts){
        if(!calledFromDBus()||message().service()!=owner||opts.value("offset").toUInt()||opts.value("prepare-authorize").toBool()){report("WRITE_REJECTED");return;}
        ingest(bluePath(opts),v);
    }
};
static int testRelay(){
    secret=QByteArray(16,0);
    bool ok=false;
    cryptFrame(false,{},QByteArray::fromHex("00000000000000000000000058e2fccefa7e3061367f1d57a4e7455a"),&ok);
    if(!ok)return 7;
    Relay check;
    QString path="/org/bluez/hci0/dev_AA_BB_CC_DD_EE_FF";
    QVariantMap opts{{"device",QVariant::fromValue(QDBusObjectPath(path))}};
    if(check.bluePath(opts)!=path)return 12;
    check.ingest(path,"!0123456789abcdef");
    if(!check.read(path,0).isEmpty())return 13;
    QJsonObject phone{{"address","AA:BB:CC:DD:EE:FF"},{"connected",true},{"eligible",true},{"selected",true}};
    QJsonObject bt{{"available",true},{"selected","AA:BB:CC:DD:EE:FF"},{"devices",QJsonArray{phone}}};
    check.update(QString::fromUtf8(QJsonDocument(QJsonObject{{"bluetooth",bt},{"timestamp_ms",QDateTime::currentMSecsSinceEpoch()}}).toJson()));
    if(check.read(path,0).isEmpty()||check.begin("private"))return 14;
    check.resetLink();
    QString other="/org/bluez/hci0/dev_11_22_33_44_55_66";
    check.ingest(other,"!0123456789abcdef");
    auto ping=cryptFrame(false,"nova23:q"+check.challenge,check.read(other,0));
    if(QJsonDocument::fromJson(ping).object()["op"].toString()!="ping" || check.begin("private"))return 15;
    auto answer=[&](){return check.tag+QByteArray::fromHex("0001")+cryptFrame(true,"nova23:a:"+check.tag+check.challenge,"pong");};
    auto old=answer();
    check.ingest(path,old);if(check.sessionLive())return 16;
    auto bad=old;bad[20]=char(bad[20]^1);check.ingest(other,bad);
    if(check.sessionLive()||check.begin("private"))return 17;
    check.ingest(other,"!0123456789abcdef");check.ingest(other,old);
    if(check.sessionLive())return 18;
    check.ingest(other,answer());
    if(!check.sessionLive()||!check.begin("test")||!check.read(path,0).isEmpty())return 19;
    auto data=cryptFrame(true,"nova23:a:"+check.tag+check.challenge,"pong");
    check.ingest(other,check.tag+QByteArray::fromHex("0002")+data.left(4));
    check.ingest(other,check.tag+QByteArray::fromHex("0102")+data.mid(4));
    if(!check.packet.isEmpty())return 20;
    check.selectPeer({});if(check.begin("test")||check.sessionLive())return 21;
    qInfo()<<"QT_RELAY_TEST_PASS";return 0;
}
int main(int argc,char **argv){
    QCoreApplication app(argc,argv);
    if(argc!=2)return 1;
    QString path=app.arguments().at(1);
    if(path=="--test")return testRelay();
    umask(0077);
    QFile keyFile(QCoreApplication::applicationDirPath()+"/link.key");
    if(!keyFile.open(QIODevice::ReadOnly))return 7;
    secret=QByteArray::fromHex(keyFile.readAll().trimmed());
    if(secret.size()!=16)return 8;
    auto parent=getppid();
    auto bus=QDBusConnection::systemBus();
    if(!bus.isConnected())return 2;
    qDBusRegisterMetaType<Interfaces>();qDBusRegisterMetaType<Objects>();
    Manager manager;Service service;Relay relay;
    QFile binding(QCoreApplication::applicationDirPath()+"/nav.id");
    if(!binding.open(QIODevice::ReadOnly))return 9;
    relay.boundAddress=QString::fromLatin1(binding.readAll().trimmed());
    if(relay.boundAddress.size()!=17)return 10;
    relay.reportPath=path+".stage";relay.report("WAIT_HEARTBEAT");
    relay.owner=bus.interface()->serviceOwner("org.bluez").value();
    auto opts=QDBusConnection::ExportAllSlots|QDBusConnection::ExportAllProperties;
    if(relay.owner.isEmpty()||!bus.registerObject(root,&manager,opts)||!bus.registerObject(svc,&service,opts)||!bus.registerObject(chr,&relay,opts))return 3;
    QLocalServer server;server.setSocketOptions(QLocalServer::UserAccessOption);
    if(!server.listen(path))return 4;
    QObject::connect(&server,&QLocalServer::newConnection,&app,[&]{while(server.hasPendingConnections())relay.acceptClient(server.nextPendingConnection());});
    auto msg=QDBusMessage::createMethodCall(relay.owner,"/org/bluez/hci0","org.bluez.GattManager1","RegisterApplication");
    msg<<QVariant::fromValue(QDBusObjectPath(root))<<QVariantMap{};
    QDBusPendingCallWatcher watcher(bus.asyncCall(msg,10000));
    QFile marker(path+".ready");
    QObject::connect(&watcher,&QDBusPendingCallWatcher::finished,&app,[&](QDBusPendingCallWatcher *w){
        QDBusPendingReply<> reply=*w;
        if(reply.isError()){qCritical()<<reply.error().message();app.exit(5);return;}
        if(!marker.open(QIODevice::WriteOnly)){app.exit(6);return;}
        marker.close();qInfo()<<"NOVA_BLE_READY";
    });
    QWebSocket ws;
    QObject::connect(&ws,&QWebSocket::textMessageReceived,&relay,&Relay::update);
    QObject::connect(&ws,&QWebSocket::disconnected,&relay,[&]{relay.selectPeer({});});
    QTimer timer;int count=0;
    QObject::connect(&timer,&QTimer::timeout,&app,[&]{
        if(getppid()!=parent){app.quit();return;}
        if(!relay.peer.isEmpty()&&!relay.current())relay.selectPeer({});
        if(!relay.sessionPath.isEmpty()&&!relay.valid(relay.sessionPath)){relay.resetLink();relay.report("SESSION_EXPIRED");}
        if(relay.client && relay.age.elapsed()>(relay.packet.isEmpty()?2000:18000))relay.finish();
        if(count++%20==0 && ws.state()==QAbstractSocket::UnconnectedState)ws.open(QUrl("ws://127.0.0.1:8765"));
    });
    timer.start(100);
    int result=app.exec();marker.remove();return result;
}
#include "relay.moc"
