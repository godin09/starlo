#pragma once
#include <QElapsedTimer>
#include <QRandomGenerator>
#include <QJsonObject>
#include <QDebug>
#include <QtEndian>
#include <functional>
#include <cmath>

// One ATT value fits even a 23 byte MTU. Only an authorized read carries data.
// A notification is a content-free wakeup because BlueZ shares subscriptions.
// A dual-mode Android phone can have a distinct bonded LE identity. Require
// explicit comparison on the touchscreen before accepting that second path.
struct SyncPeer {
    QString waiting, approved;
    int code=0;
    QElapsedTimer age;
    void reset() { waiting.clear(); approved.clear(); age.invalidate(); code=0; }
    int pending() const { return age.isValid() && age.elapsed()<30000 ? code : 0; }
    int offer(const QString &path) {
        if (path.isEmpty() || !approved.isEmpty()) return 0;
        if (!pending()) {
            waiting=path;
            code=QRandomGenerator::system()->bounded(100000,1000000);
            age.start();
        }
        return waiting==path ? code : 0;
    }
    bool authorize(int shown) {
        if (!shown || shown!=pending()) return false;
        approved=waiting; waiting.clear(); code=0; age.invalidate(); return true;
    }
};

struct CockpitSync {
    enum Op { Hello, Voice, Volume, Mute, Output, Play, Next, Previous, VoiceAck, EndAck };
    enum Result { Accepted, Busy, Rejected, Stale };
    quint32 epoch = QRandomGenerator::global()->generate() | 1u, client = 0;
    quint16 ack=0, voiceId=0, serial=0;
    int result=Accepted;
    bool desired=false, voicePending=false, confirmed=false, endPending=false;
    QElapsedTimer seen, requested, clock;
    QJsonObject current;
    std::function<int(int,int)> apply;
    bool active() const { return client && seen.isValid() && seen.elapsed()<3500; }
    void reset() {
        ++epoch; client=0; ack=0; result=Accepted; voicePending=endPending=false;
        seen.invalidate(); confirmed=false; current={}; clock.invalidate();
    }
    void request(bool muted, bool end=false) {
        if (!active()) return;
        if (!++voiceId) ++voiceId;
        voicePending=!end; endPending=end; desired=muted; requested.start();
    }
    void expire() {
        if ((voicePending || endPending) && requested.elapsed()>2400)
            voicePending=endPending=false;
    }
    static int field(QJsonValue v,double low,double high) {
        double n=v.toDouble(qQNaN());
        if (!std::isfinite(n) || n<low || n>high) return -32768;
        return qRound(n*10);
    }
    QByteArray frame() {
        expire();
        const auto data=clock.isValid() && clock.elapsed()<1800 ? current : QJsonObject{};
        const auto bt=data.value("bluetooth").toObject();
        const auto a=bt.value("volume").toObject(), m=bt.value("media").toObject();
        QByteArray b(20,0);
        b[0]=char(0xd1);
        b[1]=char((voicePending?desired:confirmed) | (bt.value("output_mode")=="bluetooth"?2:0)
            | (a.value("muted").toBool()?4:0) | (a.value("busy").toBool()?8:0)
            | (m.value("available").toBool() && !m.value("playback").toString().isEmpty()?16:0)
            | (m.value("playback")=="playing"?32:0) | (voicePending?64:0) | (endPending?128:0));
        auto put=[&](int at,int v){qToLittleEndian<quint16>(quint16(v),b.data()+at);};
        put(2,field(data.value("fuel"),0,100));
        put(4,field(data.value("battery_percent"),0,100));
        put(6,field(data.value("temperature_c"),-40,80));
        b[8]=char(a.value("available").toBool()?qBound(0,a.value("percent").toInt(),254):255);
        b[9]=char(result);
        put(10,ack); put(12,voiceId);
        qToLittleEndian<quint32>(epoch,b.data()+14);
        put(18,++serial);
        return b;
    }
    bool receive(const QByteArray &b) {
        if (b.size()!=15 || quint8(b[0])!=0xd2) return false;
        int op=quint8(b[1]), value=quint8(b[8]);
        auto id=qFromLittleEndian<quint16>(b.constData()+2);
        auto session=qFromLittleEndian<quint32>(b.constData()+4);
        auto revision=qFromLittleEndian<quint16>(b.constData()+9);
        auto origin=qFromLittleEndian<quint32>(b.constData()+11);
        if (!origin || !id || op>EndAck || value>(op==Volume?100:1)) return false;
        if (op==Hello && origin!=client && session==epoch) {
            client=origin; ack=0; ++epoch; voicePending=endPending=false; confirmed=value;
        } else if (!client || origin!=client || session!=epoch) return false;
        seen.start();
        if (id==ack) return true;
        if (ack && quint16(id-ack)>=0x8000) return false;
        expire();
        int r=Accepted;
        if (op==Hello) confirmed=value;
        else if (op==Voice || op==VoiceAck || op==EndAck) {
            if (revision!=voiceId) r=Stale;
            else if (op==EndAck) endPending=false;
            else { confirmed=value; voicePending=false; }
        } else if (op!=Hello) r=apply?apply(op,value):Rejected;
        if (r==Busy) return true; // no ACK yet, retry the same id
        ack=id; result=r;
        return true;
    }
    static void trace(const char *dir,const QByteArray &b) {
        static const bool debug=qEnvironmentVariableIntValue("VISTEON_SYNC_LOG")==1;
        if (debug) qInfo().noquote()<<"[CockpitSync]"<<dir<<b.toHex();
    }
};
