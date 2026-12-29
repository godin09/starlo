#pragma once
static bool wakePhrase(S q){
    q=cleanPhrase(q);q.remove(',');
    return q=="hey nova"||q=="hey no va"||q=="hi nova";
}
// Remember only a topic, never contact names, locations or spoken text.
static S topicFor(S q){
    q=cleanPhrase(q);
    if(q=="how far to my destination")return "distance";
    if(q=="how much time is left on my route")return "remaining";
    if(q.contains("phone")||q.contains("call")||q.contains(" and ")||q.contains("do not"))return {};
    static const QList<QPair<S,S>> rules={
        {"battery percentage","battery"},{"battery level","battery"},{"battery voltage","voltage"},
        {"fuel level","fuel"},{"my destination","destination"},{"where am i","location"},
        {"my current location","location"},{"my eta","eta"},{"next turn","turn"},
        {"what song is playing","song"},{"time remaining","remaining"},{"distance remaining","distance"}
    };
    for(const auto &r:rules)if(q==r.first||q=="what is "+r.first||q=="what is my "+r.first||q=="what's "+r.first||q=="what's my "+r.first||q=="what is my current "+r.first)return r.second;
    return {};
}
static S follow(S raw,S last){
    S q=cleanPhrase(raw);
    static const QMap<S,S> asks={{"battery","What is my battery percentage?"},{"voltage","What is my battery voltage?"},
      {"fuel","What is my fuel level?"},{"destination","What is my destination?"},{"location","Where am I?"},
      {"turn","Next turn"},{"eta","What is my ETA?"},{"song","What song is playing?"},
      {"remaining","How much time is left on my route?"},{"distance","How far to my destination?"}};
    if(!asks.contains(last))return {};
    if(L{"again","refresh","and now","how about now","what about now","say that again"}.contains(q))return asks.value(last);
    q.remove(QRegularExpression("^(?:(?:and|what about|how about) )?(?:the |my )?"));
    if(L{"battery","voltage","fuel"}.contains(last)){
        if(q=="percentage"||q=="battery"||q=="battery percentage")return asks["battery"];
        if(q=="voltage"||q=="battery voltage")return asks["voltage"];
        if(q=="fuel"||q=="fuel level")return asks["fuel"];
    }
    if(L{"location","destination","turn","distance","remaining","eta"}.contains(last)){
        if(q=="how far"||q=="how far is it"||q=="distance")return asks["distance"];
        if(q=="how long"||q=="how long to get there"||q=="time left")return asks["remaining"];
        if(q=="eta"||q=="when will we arrive")return asks["eta"];
        if(q=="next turn")return asks["turn"];
        if(q=="destination")return asks["destination"];
    }
    return {};
}
static S powerWord(S text){
    const auto q=cleanPhrase(text);
    if(L{"restart the pi","reboot the pi","restart the system","reboot the system"}.contains(q))return "restart";
    if(L{"shut down the pi","shutdown the pi","shut down the system","power off the pi"}.contains(q))return "shutdown";
    return {};
}
// A short utterance detector gates local Tiny. No continuous Whisper inference.
static int wakeLoop(){
    const S src=brio();
    while(!stopped){
        QProcess p;
        p.setChildProcessModifier([]{prctl(PR_SET_PDEATHSIG,SIGKILL);});
        p.start("parec",{"--device="+src,"--raw","--format=s16le","--rate=16000","--channels=1","--latency-msec=60"});
        if(!p.waitForStarted(1400))return 2;
        B raw;Detector d;d.live=false;
        bool reset=false;
        while(!stopped && !reset){
            if(!p.waitForReadyRead(1200))return 3;
            raw+=p.readAllStandardOutput();
            while(raw.size()>=960){
                const bool done=d.add(raw.left(960));raw.remove(0,960);
                if(!done)continue;
                if(d.voiced>=8 && d.voiced<=52 && d.speech.size()<=960*92 && d.quiet>=25){
                    p.terminate();if(!p.waitForFinished(250)){p.kill();p.waitForFinished(300);}
                    try{if(wakePhrase(decode(false,d.finish()))&&!stopped)return 0;}catch(const S&){}
                    reset=true;break;
                }
                d=Detector{};d.live=false;
            }
        }
        QThread::msleep(550);
    }
    return 4;
}
