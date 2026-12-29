#include "media.h"
#include <sys/prctl.h>
#include <QtCore>
#include <csignal>
#include <cmath>
#include <iostream>
#include <algorithm>
using S=QString;
using B=QByteArray;
using L=QStringList;
#include <sys/syscall.h>
#include <unistd.h>
#include <cerrno>
static volatile sig_atomic_t stopped=0, novaPlayerFd=-1;
static void stopNovaAudio(int){
    int saved=errno;
    stopped=1;
#if defined(SYS_pidfd_send_signal)
    int fd=novaPlayerFd;
    if(fd>=0)syscall(SYS_pidfd_send_signal,fd,SIGKILL,nullptr,0);
#endif
    errno=saved;
}
struct PlayerHandle {
    void attach(QProcess &player){
#if defined(SYS_pidfd_open) && defined(SYS_pidfd_send_signal)
        auto pid=player.processId();
        if(pid>1)novaPlayerFd=int(syscall(SYS_pidfd_open,pid,0));
#endif
        if(stopped)player.kill();
    }
    ~PlayerHandle(){
        int fd=novaPlayerFd;novaPlayerFd=-1;
        if(fd>=0)::close(fd);
    }
};
void event(QJsonObject o){
    std::cout<<QJsonDocument(o).toJson(QJsonDocument::Compact).constData()<<std::endl;
}
void status(S s){event({{"status",s}});}
B run(S name,L args,int timeout=3000,B input={}){
    QProcess proc;
    proc.setChildProcessModifier([]{prctl(PR_SET_PDEATHSIG,SIGKILL);});
    proc.start(name,args);
    if(!proc.waitForStarted(2000))throw "Could not start "+name;
    if(!input.isEmpty())proc.write(input);
    proc.closeWriteChannel();
    if(name=="curl"){
        QElapsedTimer elapsed;elapsed.start();
        while(!stopped && proc.state()!=QProcess::NotRunning && elapsed.elapsed()<timeout)proc.waitForFinished(20);
        if(stopped || proc.state()!=QProcess::NotRunning){proc.kill();proc.waitForFinished(250);throw S("Recognition stopped.");}
    }else if(!proc.waitForFinished(timeout))throw name+" timed out.";
    if(proc.exitStatus()!=QProcess::NormalExit||proc.exitCode())throw name+" failed or timed out.";
    return proc.readAllStandardOutput();
}
bool installed(S name){return !QStandardPaths::findExecutable(name).isEmpty();}
static B brioSpeech(const B &pcm){
    B result(pcm.size(),0);
    double previous=0,y=0,peak=1;
    for(int pass=0;pass<2;++pass){
        previous=y=0;
        for(qsizetype i=0;i+1<pcm.size();i+=2){
            const double x=qFromLittleEndian<qint16>(pcm.constData()+i);
            y=.96954*(y+x-previous);
            previous=x;
            if(!pass)peak=std::max(peak,std::abs(y));
            else qToLittleEndian<qint16>(qRound(y*std::min(1.,32000./peak)),result.data()+i);
        }
    }
    return result;
}
static bool chat27=false;
struct Detector {
    QList<double> noise;
    B history, speech, all;
    double start=85,end=65;
    int waitingFrames=0,n=0,hot=0,quiet=0,voiced=0;
    bool live=true;
    bool add(B frame){
        double sum=0;
        for(int i=0;i<960;i+=2){int x=qFromLittleEndian<qint16>(frame.constData()+i);sum+=double(x)*x;}
        double rms=std::sqrt(sum/480);
        all+=frame;
        int i=n++;
        if(i<16){
            if(i>=3)noise<<rms;
            if(i==15){
                std::sort(noise.begin(),noise.end());
                start=std::max(start,noise[6]*2.6);end=std::max(end,noise[6]*1.7);
                if(live)status("Listening…");
            }
            return false;
        }
        if(speech.isEmpty()){
            history+=frame;history=history.right(21120);
            hot=rms>start?hot+1:0;
            if(hot>=3){speech=history;voiced=hot;}
            else if(chat27 && live && i>=32){
                if(++waitingFrames>=3000)return true;
                all=all.right(32*960);n=32;
            }else if(i>=125)return true;
        }else{
            speech+=frame;quiet=rms<end?quiet+1:0;voiced+=rms>start;
            if(quiet>=(chat27?25:26))return true;
        }
        return n>=(chat27 && live ? 360 : 200);
    }
    B finish(bool full=false){
        const B &data=speech.isEmpty()?all:speech;
        if(data.isEmpty())throw S("No microphone audio.");
        int peak=0,clipped=0;
        for(int i=0;i<data.size();i+=2){
            int x=std::abs(int(qFromLittleEndian<qint16>(data.constData()+i)));
            peak=std::max(peak,x);clipped+=x>=32700;
        }
        double percent=200.*clipped/data.size();
        if(!full)event({{"peak_db",20*log10(std::max(1,peak)/32768.)},{"voiced_ms",30*voiced},{"clipped_percent",percent}});
        if(percent>1)throw S("Too loud. Move a little farther from the mic and speak normally.");
        if(voiced<7)throw S("Wait for Listening and speak again.");
        if(full){
            speech=all;
            // Preserve the attack, then pad to the tested capture length without
            // waiting for five seconds of actual cabin noise.
            if(speech.size()<184*960)speech.append(B(184*960-speech.size(),0));
            peak=0;
            for(int i=0;i<speech.size();i+=2)
                peak=std::max(peak,std::abs(int(qFromLittleEndian<qint16>(speech.constData()+i))));
        }
        speech=brioSpeech(speech);
        peak=1;
        for(qsizetype i=0;i<speech.size();i+=2)
            peak=std::max(peak,std::abs(int(qFromLittleEndian<qint16>(speech.constData()+i))));
        double gain=std::min(4.,27000./peak);
        for(int i=0;i<speech.size();i+=2){
            int x=qFromLittleEndian<qint16>(speech.constData()+i);
            qToLittleEndian<qint16>(qRound(x*gain),speech.data()+i);
        }
        B wav;QDataStream w(&wav,QIODevice::WriteOnly);w.setByteOrder(QDataStream::LittleEndian);
        w.writeRawData("RIFF",4);w<<quint32(36+speech.size());w.writeRawData("WAVEfmt ",8);
        w<<quint32(16)<<quint16(1)<<quint16(1)<<quint32(16000)<<quint32(32000)<<quint16(2)<<quint16(16);
        w.writeRawData("data",4);w<<quint32(speech.size());return wav+speech;
    }
};
S brio(){
    L names;S wanted=qEnvironmentVariable("VISTEON_MIC");
    for(auto line:run("pactl",{"list","short","sources"}).split('\n')){
        S name=S::fromUtf8(line.simplified().split(' ').value(1));
        if(!name.endsWith(".monitor")&&(wanted.isEmpty()?name.contains("brio",Qt::CaseInsensitive):name==wanted))names<<name;
    }
    if(names.size()!=1)throw S("Check the Brio microphone selection.");
    return names.first();
}
struct Volume{
    S source,index=qEnvironmentVariable("VISTEON_MUSIC_INPUT"),identity;
    L original,applied,oldMusic,lowMusic;
    L input(){
        S text=S::fromUtf8(run("pactl",{"get-source-volume",source}));
        auto it=QRegularExpression(R"(:\s*(\d+)\s*/)").globalMatch(text);
        L v;while(it.hasNext())v<<it.next().captured(1);
        if(v.size()!=1||v[0].toInt()<2)throw S("Check mono input level.");
        return v;
    }
    L music(){
        auto rows=QJsonDocument::fromJson(run("pactl",{"-f","json","list","sink-inputs"})).array();
        for(auto row:rows){
            auto o=row.toObject(),p=o["properties"].toObject();
            if(o["index"].toVariant().toString()!=index)continue;
            S id=p["object.serial"].toVariant().toString();
            if(id.isEmpty()||!L{"music","multimedia"}.contains(p["media.role"].toString().toLower()))break;
            id+=":"+o["client"].toVariant().toString()+":"+o["sink"].toVariant().toString();
            if(!identity.isEmpty()&&identity!=id)break;
            identity=id;
            auto channels=o["volume"].toObject();L v;
            for(auto ch:channels)v<<S::number(ch.toObject()["value"].toInt());
            if(!v.isEmpty())return v;
        }
        throw S("Selected music stream unavailable.");
    }
    void begin(bool low){
        if(!index.isEmpty()){
            if(!QRegularExpression("^[0-9]+$").match(index).hasMatch())throw S("Invalid music stream.");
            oldMusic=music();
            for(auto v:oldMusic)lowMusic<<S::number(qRound(v.toInt()*.55));
            run("pactl",L{"set-sink-input-volume",index}+lowMusic);
        }
        if(low){
            original=input();applied<<S::number(qRound(original.first().toInt()*.75));
            run("pactl",L{"set-source-volume",source}+applied);applied=input();
        }
    }
    ~Volume(){
        try{if(!original.isEmpty()&&input()==applied)run("pactl",L{"set-source-volume",source}+original);}
        catch(...){status("Check microphone volume.");}
        try{if(!oldMusic.isEmpty()&&music()==lowMusic)run("pactl",L{"set-sink-input-volume",index}+oldMusic);}
        catch(...){status("Check music volume.");}
    }
};
struct Audio {B gated,wide; int ms; int recordedBytes=0;};
Audio buffers(Detector d){
    const int ms=d.speech.size()/32;
    auto copy=d;
    auto gated=d.finish();
    // Rebuild a wide version without normalising the same samples twice.
    auto wide=copy.finish(true);
    return {gated,wide,ms,int(d.all.size())};
}
Audio record(bool low){
    Volume volume;volume.source=brio();volume.begin(low);
    Detector d; QProcess proc;B buf;
    d.live=installed("parec")&&qEnvironmentVariable("BRIO_BACKEND")!="wav";
    QTemporaryDir dir("/dev/shm/visteon-XXXXXX");
    if(!dir.isValid())throw S("RAM directory unavailable.");
    S path=dir.filePath("mic.wav");
    if(d.live){
        status("Quiet…");
        proc.start("parec",{"--device="+volume.source,"--raw","--format=s16le","--rate=16000","--channels=1","--latency-msec=60"});
    }else{
        status("Quiet 0.6s, then speak");
        proc.start("pw-record",{"--target",volume.source,"--format","s16","--channels","1","--rate","16000",path});
    }
    if(!proc.waitForStarted(2000))throw S("Could not start recording.");
    QElapsedTimer t;t.start();bool done=false;
    if(!d.live){
        while(!stopped&&t.elapsed()<6000&&!proc.waitForFinished(100)){}
        if(proc.state()==QProcess::Running){kill(proc.processId(),SIGINT);proc.waitForFinished(1500);}
        QFile f(path);if(!f.open(QFile::ReadOnly))throw S("No WAV input.");
        auto raw=f.read(256000);bool valid=false;
        if(raw.startsWith("RIFF")&&raw.mid(8,4)=="WAVE"){
            for(qsizetype i=12;i+8<=raw.size();){
                qsizetype size=qFromLittleEndian<quint32>(raw.constData()+i+4);
                if(size>raw.size()-i-8)break;
                if(raw.mid(i,4)=="fmt "&&size>=16)valid=raw.mid(i+8,16)==B::fromHex("01000100803e0000007d000002001000");
                if(valid&&raw.mid(i,4)=="data"){buf=raw.mid(i+8,size);break;}
                i+=8+size+(size%2);
            }
        }
        if(buf.size()<144000)throw S("Invalid Brio WAV recording.");
    }
    while(!stopped&&!done&&t.elapsed()<(chat27?110000:9000)){
        if(d.live){
            if(!proc.waitForReadyRead(1500))break;
            buf+=proc.readAllStandardOutput();
            if(!d.n&&(buf.startsWith("RIFF")||buf.startsWith("RF64")))throw S("Expected raw PCM.");
        }
        while(buf.size()>=960&&!done){done=d.add(buf.left(960));buf.remove(0,960);}
        if(!d.live)break;
    }
    if(proc.state()==QProcess::Running){proc.terminate();if(!proc.waitForFinished(500)){proc.kill();proc.waitForFinished(500);}}
    if(stopped||(d.live&&!done))throw S("Recording interrupted.");
    if(chat27 && d.speech.isEmpty())throw S("No speech detected. Hold Starlo to start another chat.");
    return buffers(d);
}
#include "resident.h"
static L chunks(S text){
    L parts;
    while(text.size()>180){
        auto split=text.lastIndexOf(' ',180);
        if(split<1)split=text.indexOf(' ',180);
        if(split<1)break;
        auto sentence=text.lastIndexOf(". ",split);
        if(sentence>=85)split=sentence+1;
        parts<<text.left(split);
        text=text.mid(split+1);
    }
    if(!text.isEmpty())parts<<text;
    return parts;
}
static QJsonObject pendingChat;
static void showChat(){
    if(!stopped)event({{"pcm27",true}});
    if(!stopped&&!pendingChat.isEmpty()){event(pendingChat);pendingChat={};}
}
#include "overlap.h"
void speak(S s){
    s.replace("I'm Nova,", "I'm Starlo,").replace("I am Nova,", "I am Starlo,").replace("Nova can reach your phone.", "Starlo can reach your phone.");
    s=s.section("\nFirst token",0,0).remove(QRegularExpression(R"(^\[(Cluster|Local AI)\] )")).replace("%"," percent").replace(" km/h"," kilometres per hour").simplified();
    if(!installed("pw-play"))throw S("Speaker playback unavailable.");
    std::unique_ptr<SpeechMix> mix;
    if(!qEnvironmentVariableIsSet("NOVA_SERIAL") && overlapSpeech(s,mix))return;
    const auto parts=chunks(s);
    for(const auto &piece:parts){
    if(stopped)return;
    s=piece;
    S model=qEnvironmentVariable("VISTEON_PIPER_MODEL");B wav;
    QElapsedTimer baseline;baseline.start();
    QFile cached(QCoreApplication::applicationDirPath()+"/clips/"+QString::fromLatin1(QCryptographicHash::hash(s.toUtf8(),QCryptographicHash::Sha256).toHex()));
    if(cached.open(QIODevice::ReadOnly))wav=cached.read(2000000);
    wav=padSpeech(validMono(wav)?wav:resident(s));
    if(validMono(wav) && wav.size()>44+22050){
        // Remove only part of the silence inserted by padSpeech.
        wav.remove(44,chat27?15876:11024);
        qToLittleEndian<quint32>(wav.size()-8,wav.data()+4);
        qToLittleEndian<quint32>(wav.size()-44,wav.data()+40);
    }
    if(qEnvironmentVariableIsSet("NOVA_REPORT")){
        if(!validMono(wav))throw S("Missing baseline speech.");
        std::cerr<<"Serial synthesis plus lead-in "<<baseline.elapsed()+500<<" ms"<<std::endl;
    }
    if(wav.isEmpty()&&!model.isEmpty()&&QFile::exists(model)&&installed("piper")){
        try{
            QTemporaryDir tmp("/dev/shm/visteon-piper-XXXXXX");
            if(tmp.isValid()){
                QFile audio(tmp.filePath("reply.wav"));
                run("piper",{"--model",model,"--length_scale","1.00","--output_file",audio.fileName()},15000,s.toUtf8()+"\n");
                if(audio.open(QIODevice::ReadOnly))wav=padSpeech(audio.readAll());
            }
        }catch(...){}
    }
    if(!wav.startsWith("RIFF"))wav=run("espeak-ng",{"--stdin","--stdout","-s","153","-v",qEnvironmentVariable("VISTEON_VOICE","en")},5000,s.toUtf8());
    QTemporaryFile f("/dev/shm/visteon-XXXXXX.wav");
    if(!f.open()||f.write(wav)!=wav.size()||!f.flush())throw S("Audio unavailable.");
    if(stopped)return;
    if(!mix && !qEnvironmentVariableIsSet("VOICE_DRY_RUN"))mix=std::make_unique<SpeechMix>();
    if(stopped)return;
    QProcess player;PlayerHandle playerHandle;protectChild(player);
    player.start("pw-play",{f.fileName()});
    if(!player.waitForStarted(2000))throw S("Playback unavailable.");
    playerHandle.attach(player);showChat();QElapsedTimer elapsed;elapsed.start();
    while(player.state()!=QProcess::NotRunning && !stopped && elapsed.elapsed()<60000)player.waitForFinished(12);
    if(player.state()!=QProcess::NotRunning){player.kill();player.waitForFinished(500);}
    if(!stopped && (player.exitCode() || player.exitStatus()!=QProcess::NormalExit))throw S("Playback interrupted.");
    }
}

bool unclear(S q){
    return q.isEmpty()||q.size()>300||q.contains(QRegularExpression(
        R"(\[|\]|\(|\)|<\||♪|thank you for watching|^that i['’]m a[.!?]*$|^locked as my battery bus and dates[.!?]*$)",
        QRegularExpression::CaseInsensitiveOption));
}
S canonical(S text){
    // Restrict rewrites to complete read-only questions and category searches.
    S q=text.simplified().toLower().remove(QRegularExpression("[.!?]+$"));
    auto m=QRegularExpression(R"(^(?:find|fine) (?:(?:a |the )?(?:nearby|near by)|an ear by) (petrol pumps?|petrol bunks?|hospitals?|schools?|atms?|pharmacies)$)").match(q);
    if(m.hasMatch())return "find nearby "+m.captured(1);
    if(q=="what is my destination? what is my destination")return "what is my destination";
    return text;
}
S decode(bool base,const B &wav){
    if(stopped)throw S("Cancelled.");
    QElapsedTimer timer;timer.start();
    L opts={"-q","--noproxy","*","-fsS","--connect-timeout","2","--max-time","25",
        base?"http://127.0.0.1:18082/inference":"http://127.0.0.1:8081/inference",
        "-F","file=@-;filename=voice.wav;type=audio/wav","-F","response_format=json","-F","language=en","-F","temperature=0.0"};
    S text=QJsonDocument::fromJson(run("curl",opts,28000,wav)).object()["text"].toString().simplified();
    text.remove(QRegularExpression(R"([\p{C}])"));
    event({{"model",base?"Base":"Tiny"},{"decode_ms",double(timer.elapsed())},{"recognized",!text.isEmpty()}});
    return text;
}
S recognize(const Audio& a){
    const bool shortClip=a.ms<=2000;
    status(shortClip?"Recognizing with Base…":"Recognizing with Tiny…");
    S q;
    if(shortClip){
        try{q=decode(true,a.wide);}
        catch(S){status("Base unavailable. Trying Tiny…");q=decode(false,a.gated);}
    }else{
        q=decode(false,a.gated);
        if(unclear(q)&&!stopped){
            status("Checking with Base…");
            q=decode(true,a.wide);
        }
    }
    if(stopped||unclear(q))throw S("Speech unclear. Please ask again.");
    return canonical(q);
}
