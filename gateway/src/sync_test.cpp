#include "cockpit_sync.h"
#include <QCoreApplication>
#include <QDebug>
#define TEST(x) do { if (!(x)) {qCritical()<<__LINE__<<#x;return 1;} } while(false)
int main(int argc,char**argv) {
    QCoreApplication app(argc,argv);
    SyncPeer path;
    int code=path.offer("candidate");
    TEST(code>=100000 && !path.offer("other") && !path.authorize(0) && !path.authorize(code+1));
    TEST(path.authorize(code) && path.approved=="candidate" && !path.authorize(code));
    path.reset(); TEST(path.approved.isEmpty() && !path.pending() && !path.authorize(code));
    CockpitSync s;
    s.epoch=0x10203040;
    s.current={{"fuel",0.0},{"temperature_c",25.0},{"battery_percent",58.0}};
    s.clock.start();
    TEST(s.frame().toHex()=="d10000004402fa00ff0000000000403020100100");
    s.current={};
    TEST(s.frame().mid(2,6).toHex()=="008000800080");
    auto cmd=[&](int id,int op,int v,int rev=0){
        QByteArray a(15,0);a[0]=char(0xd2);a[1]=op;a[8]=v;
        qToLittleEndian<quint16>(id,a.data()+2);
        qToLittleEndian<quint32>(s.epoch,a.data()+4);
        qToLittleEndian<quint16>(rev,a.data()+9);
        qToLittleEndian<quint32>(17,a.data()+11);
        return a;
    };
    TEST(s.receive(cmd(1,0,0)));
    TEST(s.active());
    int calls=0;
    s.apply=[&](int,int){++calls;return CockpitSync::Accepted;};
    for(int op=2;op<=7;++op) {
        auto a=cmd(op,op,op==2?42:1);
        for(int i=0;i<15;i++) TEST(!s.receive(a.left(i)));
        TEST(!s.receive(a+a));
        TEST(s.receive(a)); TEST(s.receive(a)); TEST(calls==op-1);
    }
    TEST(!s.receive(cmd(8,2,101)));
    TEST(!s.receive(cmd(6,6,1)));
    s.request(true); s.request(false); s.request(true);
    TEST(s.voicePending && s.voiceId==3 && s.desired);
    TEST(s.receive(cmd(8,8,0,1)) && s.voicePending && s.result==CockpitSync::Stale);
    TEST(s.receive(cmd(9,8,1,3)) && s.confirmed && !s.voicePending);
    TEST(s.receive(cmd(10,1,0,3)) && !s.confirmed && !s.voicePending);
    s.request(false,true); TEST(s.endPending);
    TEST(s.receive(cmd(11,9,0,4)) && !s.endPending);
    auto packet=cmd(12,2,20);
    s.apply=[](int,int){return CockpitSync::Busy;};
    TEST(s.receive(packet) && s.ack==11);
    s.apply=[](int,int){return CockpitSync::Rejected;};
    TEST(s.receive(packet) && s.ack==12 && s.result==CockpitSync::Rejected);
    s.reset(); TEST(!s.receive(packet)); TEST(!s.active());
    TEST(s.receive(cmd(1,0,1))); TEST(s.confirmed);
    qInfo()<<"SYNC_TEST_OK";
}
