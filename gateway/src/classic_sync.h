#pragma once
#include "ble_gateway.h"
#include "ble_packet_codec.h"
#include <QDBusContext>
#include <QDBusConnection>
#include <QDBusObjectPath>
#include <QDBusUnixFileDescriptor>
#include <QDBusPendingReply>
#include <QSocketNotifier>
#include <QTimer>
#include <sys/socket.h>
#include <fcntl.h>
#include <unistd.h>

class ClassicSync : public QObject, protected QDBusContext {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface","org.bluez.Profile1")
    BleGatewayState &s;
    QDBusConnection bus=QDBusConnection::systemBus();
    const QString path="/com/visteon/phone_sync";
    int fd=-1;
    QSocketNotifier *watch=nullptr;
    QByteArray buffer;
    QString peer;
    BlePacketCodec codec;
    bool streaming=false;
    bool search=false, announce=false;
    QElapsedTimer lastSearch;
    QTimer check;
    QElapsedTimer last;
    bool valid() const {
        return fd>=0 && peer==s.peerPath && s.bluetooth.currentPhone(peer);
    }
    bool senderOK() {
        if(calledFromDBus() && !s.bluezOwner.isEmpty() && message().service()==s.bluezOwner) return true;
        if(calledFromDBus()) sendErrorReply("org.bluez.Error.Rejected","Unknown caller");
        return false;
    }
    void drop() {
        if(fd<0) return;
        watch->setEnabled(false);
        watch->deleteLater();
        watch=nullptr;
        ::close(fd); fd=-1; buffer.clear();
        if(s.peerPath==peer) {
            if(lastSearch.isValid()) s.destinationPoll.invalidate();
            s.sync.reset();
            if(streaming) s.navigation.clear();
        }
        codec=BlePacketCodec{};
        streaming=false;
        search=announce=false;
        lastSearch.invalidate();
        acceptedMask=rejects=0;
        peer.clear();
    }
    void consume() {
        if(!valid()) return drop();
        char bytes[256];
        auto n=::recv(fd,bytes,sizeof bytes,MSG_DONTWAIT);
        if(n<0 && (errno==EAGAIN || errno==EINTR)) return;
        if(n<=0) return drop();
        buffer.append(bytes,n);
        while(!buffer.isEmpty()) {
            auto type=quint8(buffer[0]);
            if(type==0xd1) {
                buffer.remove(0,1);
                if(s.sync.client) s.sync.seen.start();
                auto frame=s.sync.frame();
                if(announce) {
                    frame[9]=char(quint8(frame[9])|128);
                    announce=false;
                }
                if(::send(fd,frame.data(),frame.size(),MSG_DONTWAIT|MSG_NOSIGNAL)!=frame.size()) return drop();
            } else if(type==0xd2) {
                if(buffer.size()<15) return;
                const bool hello=quint8(buffer[1])==CockpitSync::Hello;
                const bool probe=qFromLittleEndian<quint16>(buffer.constData()+9)==(s.sync.voiceId^0x8000);
                if(!s.sync.receive(buffer.left(15))) return drop();
                if(hello) search=announce=probe;
                buffer.remove(0,15);
            } else if(type==0xd5) {
                if(!search || !s.sync.active()) return drop();
                buffer.remove(0,1);
                lastSearch.start();
                const auto cmd=s.pollPhone();
                if(cmd.size()>512) return drop();
                QByteArray out(2,0);
                qToLittleEndian<quint16>(quint16(cmd.size()),out.data());
                out+=cmd;
                if(::send(fd,out.data(),out.size(),MSG_DONTWAIT|MSG_NOSIGNAL)!=out.size())return drop();
            } else if(type==0xd6) {
                if(!search || !s.sync.active()) return drop();
                if(buffer.size()<3)return;
                const auto len=qFromLittleEndian<quint16>(buffer.constData()+1);
                if(len<1 || len>512)return drop();
                if(buffer.size()<3+len)return;
                s.phoneReply(buffer.mid(3,len));
                buffer.remove(0,3+len);
                const char ack=1;
                if(::send(fd,&ack,1,MSG_DONTWAIT|MSG_NOSIGNAL)!=1)return drop();
            } else if(type==0xd4) {
                if(!s.sync.active()) return drop();
                if(buffer.size()<3) return;
                const auto len=qFromLittleEndian<quint16>(buffer.constData()+1);
                if(len<13 || len>512) return drop();
                if(buffer.size()<3+len) return;
                const QByteArray packet=buffer.mid(3,len);
                buffer.remove(0,3+len);
                const quint8 kind=quint8(packet[1]);
                const auto index=qFromLittleEndian<quint16>(packet.constData()+6);
                const auto count=qFromLittleEndian<quint16>(packet.constData()+8);
                if(kind<1 || kind>3 || index>=count || count>8192 || packet[0]!=1 ||
                   qFromLittleEndian<quint16>(packet.constData()+10)!=len-12) return drop();
                if(!streaming) { s.navigation.clear(); streaming=true; }
                // A final fragment succeeds only after schema and state validation.
                char ack=index+1==count ? 2 : 0;
                codec.receive(peer,kind,packet,[&](quint8 k,const QJsonObject &data){
                    ack=s.navigation.accept(k,data) ? 1 : 2;
                    if(ack==1) acceptedMask |= 1<<(k-1);
                });
                if(ack==2) ++rejects;
                if(::send(fd,&ack,1,MSG_DONTWAIT|MSG_NOSIGNAL)!=1) return drop();
            } else return drop();
            last.restart();
        }
    }
public:
    bool searchLive() const { return valid() && search && lastSearch.isValid() && lastSearch.elapsed()<10000; }
    int acceptedMask=0;
    unsigned rejects=0;
    bool registered=false;
    bool linked() const { return valid(); }
    explicit ClassicSync(BleGatewayState &state):s(state) {
        if(s.bluezOwner.isEmpty() || !bus.registerObject(path,this,QDBusConnection::ExportAllSlots)) return;
        const QString uuid="6f8d7121-c8a6-4b41-a44a-aa164e50e214";
        auto msg=QDBusMessage::createMethodCall(s.bluezOwner,"/org/bluez","org.bluez.ProfileManager1","RegisterProfile");
        QVariantMap options{{"Name","Visteon Sync"},{"Role","server"},{"Channel",QVariant::fromValue(quint16(21))},
                            {"RequireAuthentication",true},{"RequireAuthorization",true}};
        msg<<QVariant::fromValue(QDBusObjectPath(path))<<uuid<<options;
        auto *w=new QDBusPendingCallWatcher(bus.asyncCall(msg,5000),this);
        connect(w,&QDBusPendingCallWatcher::finished,this,[this,w]{
            QDBusPendingReply<> reply=*w;
            registered=!reply.isError();
            if(!registered) qWarning()<<"Classic sync registration failed"<<reply.error().name();
            w->deleteLater();
        });
        connect(&check,&QTimer::timeout,this,[this]{ if(fd>=0 && (!valid() || last.elapsed()>6500)) drop(); });
        check.start(300);
    }
    ~ClassicSync() override { drop(); bus.unregisterObject(path); }
public slots:
    void Release() { if(senderOK()) {registered=false; drop();} }
    void RequestDisconnection(const QDBusObjectPath &device) {
        if(senderOK() && peer==device.path()) drop();
    }
    void NewConnection(const QDBusObjectPath &device,const QDBusUnixFileDescriptor &socket,const QVariantMap &) {
        if(!senderOK()) return;
        if(!registered || !socket.isValid() || device.path()!=s.peerPath || !s.bluetooth.currentPhone(device.path())) {
            sendErrorReply("org.bluez.Error.Rejected","Selected phone required"); return;
        }
        const int next=fcntl(socket.fileDescriptor(),F_DUPFD_CLOEXEC,3);
        if(next<0) {sendErrorReply("org.bluez.Error.Rejected","No socket");return;}
        drop();
        peer=device.path(); fd=next; last.start();
        watch=new QSocketNotifier(fd,QSocketNotifier::Read,this);
        connect(watch,&QSocketNotifier::activated,this,[this]{consume();});
    }
};
