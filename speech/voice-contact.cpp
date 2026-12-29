#include <QtCore>
#include "live.h"
#include "nav.h"
#include <memory>
// Keep the output stream open before the first syllable and after the last.
static QByteArray padSpeech(QByteArray w){
    if(w.size()<44 || !w.startsWith("RIFF") || w.mid(8,8)!="WAVEfmt " ||
       w.mid(36,4)!="data" || w.mid(20,4)!=QByteArray::fromHex("01000100") ||
       qFromLittleEndian<quint16>(w.constData()+34)!=16)return w;
    const auto rate=qFromLittleEndian<quint32>(w.constData()+24);
    const auto bytes=qFromLittleEndian<quint32>(w.constData()+40);
    if(rate<8000 || rate>96000 || bytes!=w.size()-44 || bytes%2)return w;
    w.insert(44,QByteArray((rate/2)*2,0));
    w.append(QByteArray((rate/5)*2,0));
    qToLittleEndian<quint32>(w.size()-8,w.data()+4);
    qToLittleEndian<quint32>(w.size()-44,w.data()+40);
    return w;
}
using S=QString;
using B=QByteArray;
using L=QStringList;
B run(S,L,int,B);
struct SpeechMix {
    QString id,serial,sink;
    L before,low;
    static bool song(const QJsonObject &o){
        auto p=o["properties"].toObject();
        return !o["corked"].toBool() && !o["mute"].toBool() &&
            p["media.name"].toString().endsWith(" (codec SBC)",Qt::CaseInsensitive) &&
            p["media.role"].toString().compare("Communication",Qt::CaseInsensitive)!=0;
    }
    L levels(){
        auto rows=QJsonDocument::fromJson(run("pactl",{"-f","json","list","sink-inputs"},1500,{})).array();
        L values;
        for(auto row:rows){
            auto o=row.toObject(),p=o["properties"].toObject();
            auto index=o["index"].toVariant().toString();
            if(!id.isEmpty() && id!=index)continue;
            if(id.isEmpty() && !song(o))continue;
            if(!id.isEmpty() && !p["media.name"].toString().endsWith(" (codec SBC)",Qt::CaseInsensitive))return {};
            if(p["media.role"].toString().compare("Communication",Qt::CaseInsensitive)==0)return {};
            auto key=p["object.serial"].toVariant().toString();
            auto output=o["sink"].toVariant().toString();
            if(key.isEmpty() || output.isEmpty() || index.isEmpty() || !values.empty())return {};
            if(!id.isEmpty() && (key!=serial || output!=sink))return {};
            serial=key;sink=output;
            if(id.isEmpty())candidate=index;
            auto channels=o["volume"].toObject();
            if(channels.size()!=2)return {};
            for(auto ch:channels){
                int v=ch.toObject()["value"].toInt(-1);
                if(v<0 || v>65536)return {};
                values<<S::number(v);
            }
        }
        return values;
    }
    S candidate;
    SpeechMix(){
        try{
            before=levels();
            if(before.size()!=2 || before.first()!=before.last())return;
            id=candidate;
            if(levels()!=before)return;
            for(auto v:before)low<<S::number(qRound(v.toInt()*.55));
            run("pactl",L{"set-sink-input-volume",id}+low,1500,{});
        }catch(...){}
    }
    ~SpeechMix(){
        try{
            if(!low.empty() && levels()==low)
                run("pactl",L{"set-sink-input-volume",id}+before,1500,{});
        }catch(...){}
    }
};
#include "voice.cpp"
#include "match.h"
#include "conversation.h"
#include "early.h"

static bool asksTitle(const S &text){
    static const QRegularExpression title(R"(^(?:(?:what|which) (?:song|track|music) (?:is playing|is this|am i listening to)|what(?: is|['’]s) playing|what(?: is|['’]s) the name of (?:this|the current) (?:song|track))(?: (?:right )?now)?$)");
    static const QRegularExpression more(R"(^(?:what(?: is|'s|’s) (?:the )?(?:current song|current track|song name|track name|name of this song)|what song(?: is|'s|’s) playing|which song is this|name this song)(?: (?:right )?now)?$)");
    return title.match(cleanPhrase(text)).hasMatch() || more.match(cleanPhrase(text)).hasMatch();
}

static bool blockRetry(const S &first,const S &second){
    static const QRegularExpression veto(R"(\b(?:never|cancel|stop|not|don['’]?t|no|why|how|what|when|where|who|which)\b)");
    if(!veto.match(cleanPhrase(first)).hasMatch())return false;
    return !intent(second).isEmpty() || !powerWord(second).isEmpty() ||
        !playback(cleanPhrase(second).toStdString()).empty();
}

#include "quick.h"
#include "policy.h"
#include "quick-contact.h"
static S quickQuestion(S text){
    text=text.simplified().toLower();
    if(text.endsWith('?') || text.endsWith('.') || text.endsWith('!'))text.chop(1);
    const S result=S::fromStdString(QuickFacts::lookup(text.toStdString()));
    if(result.isEmpty() || unclear(result) || !intent(result).isEmpty() ||
       !powerWord(result).isEmpty() || !playback(cleanPhrase(result).toStdString()).empty())return {};
    return result;
}
static int checkQuestions(){
    const S last;
    const bool retryName=false;
    int count=0;
    for(const auto &kv:QuickFacts::forms()){
        S q=S::fromStdString(kv.first)+"?";
        if(quickQuestion(q)!=S::fromStdString(kv.second))return 81;
        for(S prefix:{"do not ","never ","call ","restart ","turn down ","find ","dial "}){
            if(!quickQuestion(prefix+q).isEmpty())return 82;
        }
        if(!quickQuestion(q+" and call Godwin").isEmpty())return 83;
        auto first=intent(q);
                static const QRegularExpression fast(R"(^(?:where am i|what(?: is|['’]s) (?:my |the )?(?:current )?(?:battery percentage|battery level|destination|time|location|fuel level|battery voltage)|what time is it)$)");
        if(!stopped && (retryName || (follow(q,last).isEmpty() && topicFor(q).isEmpty() && powerWord(q).isEmpty() && !novaFact(q) && !fast.match(cleanPhrase(q)).hasMatch() && !asksTitle(q) && first.isEmpty() && playback(cleanPhrase(q).toStdString()).empty()))){
            ++count;
        }
    }
    std::cout<<"RETRY_CHECK: "<<count<<" of "<<QuickFacts::forms().size()<<" exact question variants bypass a previous Base retry (empty context)."<<std::endl;
    return count?0:84;
}
static S spokenAnswer(S reply){
    if(!reply.startsWith("[Cluster] "))return reply;
    S text=reply.mid(10);
    auto eta=QRegularExpression(R"(^Estimated arrival is ([01]\d|2[0-3]):([0-5]\d) by the Pi clock\.$)").match(text);
    if(eta.hasMatch()){
        int h=eta.captured(1).toInt(),m=eta.captured(2).toInt();
        S minutes=m==0?"":(m<10?" oh ":" ")+S::number(m);
        return "By the cluster clock, you should arrive at "+S::number(h%12?h%12:12)+minutes+(h<12?" A M.":" P M.");
    }
    auto song=QRegularExpression(R"(^(\d{1,4}):([0-5]\d) of (\d{1,4}):([0-5]\d)\.$)").match(text);
    if(song.hasMatch()){
        auto duration=[](int m,int s)->S{
            S a=m?S::number(m)+(m==1?" minute":" minutes"):S();
            if(s||!m)a+=(m?" and ":"")+S::number(s)+(s==1?" second":" seconds");
            return a;
        };
        return "You’re "+duration(song.captured(1).toInt(),song.captured(2).toInt())+
               " into a track lasting "+duration(song.captured(3).toInt(),song.captured(4).toInt())+".";
    }
    return reply;
}
static S volumeC(int level,bool up){
    static const L small={"zero","one","two","three","four","five","six","seven","eight","nine",
        "ten","eleven","twelve","thirteen","fourteen","fifteen","sixteen","seventeen","eighteen","nineteen"};
    static const L tens={"","","twenty","thirty","forty","fifty","sixty","seventy","eighty","ninety"};
    if(level<0||level>100)return {};
    S words;
    if(level==100)words="one hundred";
    else if(level<20)words=small.at(level);
    else{
        words=tens.at(level/10);
        if(level%10)words+=" "+small.at(level%10);
    }
    return S("Volume %1 to %2 percent.").arg(up?"up":"down",words);
}
#include "contact_repeat.h"
static bool cabinQuestion(const S& text){
    const auto n=P1::norm(text).toLower();
    static const QRegularExpression prefix(R"(^(what|who|why|where|when|which|how|explain)\s)");
    static const QRegularExpression action(R"(\b(call|dial|play|pause|stop|mute|unmute|restart|reboot|shutdown|power|volume|skip|send|text|message|navigate|navigation|open|close|turn|switch|cancel|online|delete|forget|clear|and|then|please)\b)");
    return prefix.match(n).hasMatch() && !action.match(n).hasMatch()
        && !P1::control(n) && !P1::mixed(n) && !P1::negative(n);
}
static bool cabinNegative(const S& text){
    return !text.isEmpty() && P1::negative(P1::norm(text));
}
static S cabinDecode(const B& input,const B& wide,qint64 elapsed,S& original){
    S raw;
    original.clear();
    // A rejected first pass must never become a second chance to issue a command.
    S candidate;
    try{candidate=singleDecode(input,elapsed,&raw,1);}
    catch(const S& reason){
        // Preserve the existing local contact preview for repeated names only.
        if(reason=="Please say one command at a time." && !cabinNegative(raw))original=raw;
        throw;
    }
    if(stopped || cabinNegative(raw) || cabinNegative(candidate))throw S("Please repeat the command.");
    if(cabinQuestion(raw) && cabinQuestion(candidate)){
        original=raw;
        return candidate;
    }
    const S full=singleDecode(wide,elapsed,&original);
    if(stopped || cabinNegative(original) || cabinNegative(full) ||
       P1::norm(raw)!=P1::norm(original) || P1::norm(candidate)!=P1::norm(full)){
        original.clear();
        throw S("Please repeat the command.");
    }
    return full;
}
int main(int argc,char** argv){
    if(argc==3 && S::fromUtf8(argv[1])=="--cabin-probe"){
        QCoreApplication probeApp(argc,argv);
        QFile f;if(!f.open(stdin,QIODevice::ReadOnly))return 96;
        const B input=f.readAll();
        if(input.size()<46 || input.size()>96044 || !input.startsWith("RIFF") || input.mid(36,4)!="data")return 97;
        B wide=input.leftJustified(176684,0);
        qToLittleEndian<quint32>(176676,wide.data()+4);
        qToLittleEndian<quint32>(176640,wide.data()+40);
        S raw;
        try{
            const bool fast=S::fromUtf8(argv[2])=="320";
            const S out=fast?cabinDecode(input,wide,-1,raw):singleDecode(wide,-1,&raw,0);
            if(cabinNegative(raw) || cabinNegative(out))throw S("Please repeat the command.");
            std::cout<<"TEXT "<<out.toStdString()<<std::endl;
            return 0;
        }catch(const S& reason){
            if(reason=="Please say one command at a time." || reason=="Please say that again." ||
               reason=="Please repeat the command."){
                std::cout<<"REJECT "<<reason.toStdString()<<std::endl;
                return 42;
            }
            std::cout<<"ERROR "<<reason.toStdString()<<std::endl;
            return 43;
        }
    }
    if(argc==2 && S::fromUtf8(argv[1])=="--cabin-check"){
        if(!cabinQuestion("What is your name?") || !cabinQuestion("How does a car engine work?"))return 81;
        for(auto phrase:{"Do not pause music.","Pause music.","Call Sam","What time is it and call Sam","How to reboot","Who should I dial"})
            if(cabinQuestion(phrase))return 82;
        std::cout<<"QUESTION_FILTER_PASS"<<std::endl;
        try{
            auto result=singleText("Do not pause music.");
            if(!P1::negative(P1::norm(result)))return 83;
            std::cout<<"NEGATION_RETAINED"<<std::endl;
        }catch(const S&){
            std::cout<<"NEGATION_BLOCKED"<<std::endl;
        }
        return 0;
    }
    if(argc==2 && std::string(argv[1])=="--check-questions"){QCoreApplication testApp(argc,argv);return checkQuestions();}
    QCoreApplication app(argc,argv);
    auto args=app.arguments();
    if(args.contains("--test2")){check600();singleChecks();RepeatContact::checks();
        if(!spokenAnswer("[Cluster] Estimated arrival is 00:01 by the Pi clock.").endsWith("12 oh 1 A M.") ||
           !spokenAnswer("[Cluster] Estimated arrival is 12:00 by the Pi clock.").endsWith("12 P M.") ||
           !spokenAnswer("[Cluster] Estimated arrival is 19:35 by the Pi clock.").endsWith("7 35 P M.") ||
           spokenAnswer("[Cluster] 1:09 of 3:01.")!="You’re 1 minute and 9 seconds into a track lasting 3 minutes and 1 second." ||
           spokenAnswer("Now playing 4:00.")!="Now playing 4:00.")return 95;
        std::cout<<"SPOKEN_FORMAT_PASS"<<std::endl;
        if(volumeC(35,false)!="Volume down to thirty five percent." ||
           volumeC(100,true)!="Volume up to one hundred percent." ||
           volumeC(19,false)!="Volume down to nineteen percent." ||
           volumeC(40,true)!="Volume up to forty percent.")return 94;
        std::cout<<"SPEECH_C_CHECK_PASS"<<std::endl;
        for(S q:{"open maps","mute","set volume to 35","dark mode","find nearby schools",
                 "do not open maps","What is the capital of Japan?","hang up","use aux"}){
            if(P1::retry(q,unclear(q),false) || P1::allowRetryResult("noise",q,false) != P1::question(q))return 91;
        }
        for(S q:{"play and pause","resume then stop","volume up and down","next and previous","mute and unmute"})
            if(!P1::mixed(q))return 92;
        if(!P1::retry("(noise)",true,false) || !P1::retry("call Karthik",false,true) ||
           P1::allowRetryResult("don't call","call Karthik",true) ||
           P1::allowRetryResult("unknown","don’t change volume",false))return 93;
        std::cout<<"PHASE1_GATE_PASS"<<std::endl;
        if(!novaFact("Give me a driving summary.") || !novaFact("What is my battery and volume?") ||
            !novaFact("Audio status") || !novaFact("How much time to reach?"))return 71;
        for(S s:{"do not call anyone","call Ravi","increase volume","audio status and restart","shut down","please skip the song","don't give me a trip update"})
            if(novaFact(s))return 72;
        const S sentence="You have 3.5 kilometres to go. Estimated arrival is ten thirty. Then turn right.";
        if(sentences(sentence).size()<2 || sentences(sentence).first()!="You have 3.5 kilometres to go." || sentences(sentence).join(" ")!=sentence)return 73;
        if(!validMono(B::fromHex("524946462800000057415645666d742010000000010001002256000044ac000002001000646174610400000001020304")) || validMono(B("oops")))return 74;
        for(S s:{"turn down the music","lower the music","make it a little quieter"})
            if(intent(s)["delta"].toInt()!=-5)return 51;
        for(S s:{"turn up the audio","make my music louder","raise the speaker"})
            if(intent(s)["delta"].toInt()!=5)return 52;
        if(!asksTitle("What's the current song?") || !asksTitle("What song's playing?") ||
            intent("place a call to Karthik")["name"]!="karthik" ||
            !intent("call logs").isEmpty() || !intent("do not lower the music").isEmpty() ||
            !blockRetry("how do I lower the music","lower the music") ||
            !blockRetry("don't call Karthik","call Karthik"))return 53;
        if(follow("And voltage?","battery")!="What is my battery voltage?" ||
           !follow("call Sam","fuel").isEmpty() || !follow("again","").isEmpty() ||
           topicFor("What is my current battery percentage?")!="battery" ||
           follow("how far","destination")!="How far to my destination?" ||
           !wakePhrase("Hey, Nova!") || wakePhrase("Hey Nova call Sam") ||
           !powerWord("do not restart the pi").isEmpty() || powerWord("Reboot the Pi")!="restart")return 41;
        QJsonObject stream{{"properties",QJsonObject{{"media.name","Phone (codec SBC)"}}}};
        if(!SpeechMix::song(stream))return 11;
        stream["corked"]=true;
        if(SpeechMix::song(stream) || SpeechMix::song({{"properties",QJsonObject{{"media.name","Phone (codec CVSD)"}}}}))return 12;
        if(!asksTitle("What song is playing?") || !asksTitle("What's playing right now?") ||
           asksTitle("What song is playing and skip it") || asksTitle("Play this song"))return 9;
        auto sample=B::fromHex("524946462800000057415645666d742010000000010001002256000044ac000002001000646174610400000001020304");
        auto padded=padSpeech(sample);
        if(padded.size()!=sample.size()+30870 || padded.mid(44+22050,4)!=sample.right(4) ||
           qFromLittleEndian<quint32>(padded.constData()+40)!=30874 ||
           qFromLittleEndian<quint32>(padded.constData()+4)!=padded.size()-8 ||
           padSpeech(sample.left(46))!=sample.left(46))return 10;
        if(intent("reduce the volume.")["delta"].toInt()!=-5 ||
           intent("Increase the volume.")["delta"].toInt()!=5 ||
           !intent("do not call Cartic").isEmpty() || !intent("cancel Calcartic").isEmpty())return 6;
        for(S s:{"Please increase the volume.","volume up","turn it up","Raise my music volume"})
            if(intent(s)["delta"].toInt()!=5)return 1;
        for(S s:{"Reduce volume","Can you lower the volume?","Volume down","turn the sound down please"})
            if(intent(s)["delta"].toInt()!=-5)return 2;
        for(S s:{"do not call Karthik","don't increase volume","volume down and call Sam","call history","what is the volume","increase volume to 90"})
            if(!intent(s).isEmpty())return 3;
        const S target="/hfp/dev_00_00_00_00_00_01";
        QJsonArray list{QJsonObject{{"name","Karthik Raj"},{"number","5550100"}}};
        QJsonObject book{{"mac","00:00:00:00:00:01"},{"contact_list",list}};
        S person=intent("Call Kartik.")["name"].toString();
        for(S heard:{"call Cartic.","Calcartic","Call Karthik"}){
            auto a=intent(heard);
            if(a["type"]!="lookup" || lookup(target,a["name"].toString(),book)["number"]!="5550100")return 7;
        }
        if(lookup(target,person,book)["number"]!="5550100" || lookup(target+"9",person,book).contains("number"))return 4;
        list.append(QJsonObject{{"name","Kartik S"},{"number","5550101"}});
        book["contact_list"]=list;
        if(lookup(target,person,book).contains("number"))return 5;
        if(lookup(target,"Cartic",book).contains("number"))return 8;
        list.append(QJsonObject{{"name","Srinivas Raj"},{"number","5550102"}});
        book["contact_list"]=list;
        if(lookup(target,"Sreenivas",book)["number"]!="5550102")return 15;
        list.append(QJsonObject{{"name","Srinivas Raj"},{"number","5550103"}});
        book["contact_list"]=list;
        if(lookup(target,"Srinivas Raj",book)["choices"].toList().size()!=2)return 16;
        QJsonArray sampleNames;
        for(S n:{"Godwin Raj","Godwin","J Godwin","Godvin","Godwin S"})
            sampleNames.append(QJsonObject{{"name",n},{"number",S::number(5550120+sampleNames.size())}});
        book["contact_list"]=sampleNames;
        auto opts=lookup(target,"Godwin",book);
        auto choices=opts.value("choices").toList();
        if(opts.contains("number") || choices.size()!=5 || choices.first().toMap().value("name").toString()!="Godwin")return 18;
        if(lookup(target,"God win",book).value("choices").toList().size()!=3)return 19;
        if(lookup(target+"9","Godwin",book).contains("choices"))return 20;
        auto text=S("This is a long response. ").repeated(22).simplified();
        if(chunks(text).join(" ")!=text)return 17;
        return 0;
    }
    signal(SIGTERM,stopNovaAudio);signal(SIGHUP,[](int){stopped=1;});signal(SIGINT,[](int){stopped=1;});
    try{
        if(args.contains("--cancel28") && qEnvironmentVariableIsSet("VOICE_DRY_RUN")){
            chat27=true;
            speak("I'm Starlo, your cockpit assistant.");
            return stopped?0:98;
        }
        if(args.contains("--silence30")){
            chat27=true;
            Detector d;
            B quietFrame(960,0), loud(960,0);
            for(int i=0;i<480;++i)qToLittleEndian<qint16>(i%2?3000:-3000,loud.data()+2*i);
            for(int i=0;i<2700;++i)if(d.add(quietFrame))return 91;
            if(d.all.size()>32*960)return 92;
            for(int i=0;i<230;++i)if(d.add(loud))return 93;
            for(int i=0;i<24;++i)if(d.add(quietFrame))return 94;
            if(!d.add(quietFrame))return 95;
            Detector silent;
            int n=0;
            while(!silent.add(quietFrame) && n<3100)++n;
            if(n<2999 || n>3050)return 96;
            chat27=false;
            Detector single;
            for(int i=0;i<125;++i)if(single.add(quietFrame))return 97;
            if(!single.add(quietFrame))return 98;
            std::cout<<"CHAT_WAIT_AND_ONE_TAP_PASS"<<std::endl;
            return 0;
        }
        if(args.contains("--probe28")){
            QFile input;if(!input.open(stdin,QIODevice::ReadOnly))return 96;
            std::cout<<singleDecode(input.readAll(),-1,nullptr,args.contains("--medium")?2:int(args.contains("--short"))).toStdString()<<std::endl;
            return 0;
        }
        if(args.contains("--single-probe")){
            QFile input;
            if(!input.open(stdin,QIODevice::ReadOnly))return 96;
            QElapsedTimer t;t.start();
            S text=singleDecode(input.readAll(),-1);
            if(!asksTitle(text))return 97;
            std::cout<<"SINGLE_DECODE_MS "<<t.elapsed()<<std::endl;
            return 0;
        }
        if(args.contains("--nova-render-only"))return renderOnly();
        if(args.contains("--demo-lag")){
            speak("Your battery is at seventy percent. Fuel is at forty percent. You have twelve minutes remaining.");
            return 0;
        }
        if(args.contains("--warm"))return hostSpeech();
        if(args.contains("--nova"))return wakeLoop();
        if(args.contains("--probe")){
            for(S text:{"Volume down to thirty five percent.","Now playing Midnight Drive."}){
                QElapsedTimer t;t.start();
                if(resident(text).size()<1024)return 31;
                std::cout<<"Resident Piper synthesis "<<t.elapsed()<<" ms"<<std::endl;
            }
            return 0;
        }
        if(args.size()==4 && args[1]=="--panel" && (args[2]=="--raised" || args[2]=="--lowered")){
            int level=args[3].toInt();
            if(level<1 || level>100)return 1;
            status("Replying…");
            speak(volumeC(level,args[2]=="--raised"));
            return 0;
        }
        if(args.contains("--sample")){
            speak("Your music is playing. Would you like to call Karthik?");
            return 0;
        }
        P1::Timing timer;
        QElapsedTimer captureTime;captureTime.start();
        chat27=args.contains("--chat27");
        auto clip=[](){
            std::unique_ptr<SpeechMix> captureMix;
            if(qEnvironmentVariable("VISTEON_MUSIC_INPUT").isEmpty() &&
               !qEnvironmentVariableIsSet("VOICE_DRY_RUN"))
                captureMix=std::make_unique<SpeechMix>();
            return record(false);
        }();
        timer.mark("capture");
        if(chat27){
            if(stopped)return 1;
            status("Understanding…");
            const bool brief=clip.ms>0 && clip.ms<=2900 &&
                QFile::exists(QCoreApplication::applicationDirPath()+"/short-ok");
            const auto captured=captureTime.elapsed();
            S spoken;
            if(brief){
                try{spoken=singleDecode(clip.gated,captured,nullptr,true).simplified();}
                catch(const S&){if(stopped)return 1;}
            }
            if(spoken.isEmpty() && !stopped)spoken=singleDecode(clip.wide,captured).simplified();
            if(stopped || spoken.isEmpty())return 1;
            if(QRegularExpression("^(stop|stop chat|end chat|stop listening|goodbye (nova|starlo)|bye (nova|starlo)|end conversation|stop talking|that is all|that's all|i don['’]t want to talk( about it)?|i need a break|maybe later)[.!?]*$",QRegularExpression::CaseInsensitiveOption).match(spoken).hasMatch()){
                event({{"error","Chat stopped."}});return 0;
            }
            status("Thinking…");
            const auto local=StarNav::parse(spoken).isEmpty() ? StarLive::answer(spoken) :
                S("Tap my icon once, then say navigate to and the place name. Chat does not start routes.");
            if(!local.isEmpty()){
                if(stopped)return 1;
                pendingChat=QJsonObject{{"chat27",true},{"question",spoken},{"text",local},{"action",QJsonObject{}}};
                status("Replying...");
                speak(local);
                showChat();
                return stopped?1:0;
            }
            QProcess ask;
            ask.setChildProcessModifier([]{prctl(PR_SET_PDEATHSIG,SIGKILL);});
            ask.start(QCoreApplication::applicationDirPath()+"/../worker",L{"ask",qEnvironmentVariable("VISTEON_SOCKET"),"@talk27 "+spoken});
            if(!ask.waitForStarted(2000))throw S("Chat unavailable.");
            QElapsedTimer wait;wait.start();
            while(!stopped && wait.elapsed()<63000 && ask.state()!=QProcess::NotRunning)ask.waitForFinished(50);
            if(stopped)return 1;
            auto reply=S::fromUtf8(ask.readAllStandardOutput()).section("\nFirst token",0,0).trimmed();
            if(ask.state()!=QProcess::NotRunning || ask.exitCode() || reply.isEmpty())throw S("Chat unavailable.");
            pendingChat=QJsonObject{{"chat27",true},{"question",spoken},{"text",reply},{"action",QJsonObject{}}};
            status("Replying…");
            speak(reply);
            showChat();
            // Context reset does not switch off an explicitly started conversation.
            return stopped?1:0;
        }
        if(args.contains("--bench-command")){
            for(bool basePass:{false,true}){
                auto phrase=decode(basePass,basePass?clip.wide:clip.gated);
                auto a=intent(phrase);
                S kind=unclear(phrase)?"unclear":asksTitle(phrase)?"song":a["type"].toString("other");
                QJsonObject report{{"result",kind},{"step",a["delta"].toInt()}};
                bool ok=false;
                if(args.last()=="Call Karthik"){
                    QJsonArray list{QJsonObject{{"name","Karthik Raj"},{"number","5550100"}}};
                    QJsonObject book{{"mac","00:00:00:00:00:01"},{"contact_list",list}};
                    ok=kind=="lookup" && lookup("/hfp/dev_00_00_00_00_00_01",a["name"].toString(),book).value("number").toString()=="5550100";
                    report.insert("testContactMatched",ok);
                }else if(args.last()=="Turn down the music"){
                    ok=kind=="step" && a["delta"].toInt()==-5;
                }else ok=kind=="song";
                report.insert("passed",ok);
                event(report);
                if(ok)break;
            }
            return 0;
        }
        if(args.contains("--compare")){
            for(bool base:{true,false}){
                try{decode(base,clip.gated);}catch(S e){event({{"error",e}});}
            }
            return 0;
        }
        if(!args.contains("--panel"))return 1;
        status("Listening finished. Recognizing…");
        S q;
        
        S original;
        try{
            const int bytes=clip.recordedBytes;
            const auto root=QCoreApplication::applicationDirPath();
            int mode=0;
            if(bytes>0 && bytes%2==0 && bytes<=clip.wide.size()-44 &&
               clip.wide.startsWith("RIFF") && clip.wide.mid(36,4)=="data" &&
               clip.wide.mid(24,4)==B::fromHex("803e0000")){
                if(bytes<=3000*32)mode=1;
                else if(bytes<=4250*32 && QFile::exists(root+"/tap450"))mode=2;
            }
            B input=clip.wide;
            if(mode){
                // Keep every captured frame, including pauses and the start of negations.
                input.truncate(44+bytes);
                qToLittleEndian<quint32>(36+bytes,input.data()+4);
                qToLittleEndian<quint32>(bytes,input.data()+40);
            }
            if(mode==1){
                q=cabinDecode(input,clip.wide,captureTime.elapsed(),original);
            }else{
                q=singleDecode(input,captureTime.elapsed(),&original,mode);
                if(cabinNegative(original) || cabinNegative(q))throw S("Please repeat the command.");
            }
        }
        catch(const S& error){
            if(stopped || error!="Please say one command at a time.")throw;
            const auto lookup=RepeatContact::fromRecording(original,clip);
            if(stopped || lookup.isEmpty())throw;
            event({{"localIntent",lookup}});
            return 0;
        }
        timer.mark("tiny");
        if(P1::mixed(q) || (P1::negative(q) && (P1::control(q) || P1::brainAction(q)) &&
           playback(cleanPhrase(q).toStdString()).empty()))throw S("Please give one command.");
        const S last=qEnvironmentVariable("VISTEON_TOPIC");
        auto first=intent(q);
        if(first.isEmpty() && playback(cleanPhrase(q).toStdString()).empty() &&
           powerWord(q).isEmpty() && !asksTitle(q) && !novaFact(q) && follow(q,last).isEmpty()){
            const S fact=(StarLive::greeting(q) || StarLive::sensors(q) || !StarNav::parse(q).isEmpty() || StarLive::settings(q)>=0 || !StarLive::help(q).isEmpty()) ? q : (quickQuestion(q));
            if(!fact.isEmpty())q=fact;
            else if(P1::incompleteControl(q))throw S("Please repeat the command.");
        }
        if(stopped||unclear(q))throw S("Please say that again.");
        timer.mark("resolved");
        const auto nav=StarNav::parse(q);
        if(!nav.isEmpty()){
            if(stopped || cabinNegative(original) || cabinNegative(q))return 1;
            if(nav["type"]=="placeHint"){status("Replying...");speak(nav["message"].toString());}
            else event({{"localIntent",nav}});
            return 0;
        }
        const auto local=StarLive::answer(q);
        if(!local.isEmpty()){
            if(!stopped){status("Replying...");speak(local);}
            return stopped?1:0;
        }
        const int section=StarLive::settings(q);
        if(section>=0){
            if(!stopped)event({{"localIntent",QJsonObject{{"type","settingsSection"},{"section",section}}}});
            return 0;
        }
        const auto direct=StarLive::media(q);
        if(!direct.isEmpty()){
            if(!stopped)event({{"playback",direct}});
            return 0;
        }
        q=canonical(q);
        auto linked=follow(q,last);
        if(!linked.isEmpty())q=linked;
        const auto power=powerWord(q);
        if(!power.isEmpty()){
            if(!stopped)event({{"localIntent",QJsonObject{{"type","powerAsk"},{"operation",power},{"heard",q}}}});
            return 0;
        }
        auto action=intent(q);
        if(!action.isEmpty()){
            action.insert("heard",q);
            if(!stopped)event({{"localIntent",action}});
            return 0;
        }
        auto method=playback(q.simplified().toLower().toStdString());
        if(!method.empty()){if(!stopped)event({{"playback",S::fromStdString(method)}});return 0;}
        const bool title=asksTitle(q);
        if(title)q="What song is playing?";
        status(title?"Checking song…":"Thinking…");
        auto reply=S::fromUtf8(run(QDir::homePath()+"/VisteonTrip/worker",{"ask",qEnvironmentVariable("VISTEON_SOCKET"),q},65000));
        if(reply.startsWith("[Cluster] ") && !topicFor(q).isEmpty() && !stopped)
            event({{"topic",topicFor(q)}});
        if(title && reply.startsWith("[Cluster] ") && !reply.contains("unavailable",Qt::CaseInsensitive))
            reply.replace(0,10,"Now playing ");
        if(!stopped){status("Replying…");speak(spokenAnswer(reply));}
    }catch(S e){event({{"error",e}});return 1;}
    return 0;
}
