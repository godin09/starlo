#pragma once
#include <cstdio>
// The existing resident host returns a full WAV. A separate client lets
// the player start silently while the host works on a complete sentence.
static bool validMono(const B &w){
    return w.size()>44 && w.size()<=16*1024*1024 && w.startsWith("RIFF") &&
        w.mid(8,8)=="WAVEfmt " && w.mid(36,4)=="data" &&
        w.mid(20,4)==B::fromHex("01000100") &&
        qFromLittleEndian<quint32>(w.constData()+24)==22050 &&
        qFromLittleEndian<quint16>(w.constData()+34)==16 &&
        qFromLittleEndian<quint32>(w.constData()+40)==w.size()-44 && w.size()%2==0;
}
static int renderOnly(){
    QFile input;
    if(!input.open(stdin,QIODevice::ReadOnly))return 60;
    B bytes=input.readAll();
    if(bytes.isEmpty()||bytes.size()>8192)return 61;
    QFile cached(QCoreApplication::applicationDirPath()+"/clips/"+QString::fromLatin1(QCryptographicHash::hash(bytes,QCryptographicHash::Sha256).toHex()));
    B w;
    if(cached.open(QIODevice::ReadOnly))w=cached.read(2000000);
    if(!validMono(w))w=resident(S::fromUtf8(bytes));
    if(!validMono(w))return 62;
    return std::fwrite(w.constData(),1,w.size(),stdout)==size_t(w.size())&&std::fflush(stdout)==0?0:63;
}
static L sentences(const S &text){
    L result;
    for(auto item: chunks(text)){
        // Only split at full stops followed by spaces, never decimals or initials.
        while(item.size()>46){
            int i=-1;
            for(int p=16;p<item.size()-12 && p<75;++p){
                if((item[p]=='.' || item[p]=='?' || item[p]=='!') && item[p+1]==' ' && item[p+2].isUpper() &&
                   item[p-2]!=' ' && item[p-1]!='.' &&
                   !item.left(p).endsWith(" Dr") && !item.left(p).endsWith(" Mr") &&
                   !item.left(p).endsWith(" Mrs") && !item.left(p).endsWith(" St")){
                    i=p;break;
                }
            }
            if(i<0)break;
            result<<item.left(i+1);item=item.mid(i+2);
        }
        if(!item.isEmpty())result<<item;
    }
    return result;
}
static void protectChild(QProcess &p){
    p.setChildProcessModifier([]{prctl(PR_SET_PDEATHSIG,SIGKILL);});
}
static bool overlapSpeech(const S &phrase,std::unique_ptr<SpeechMix>& mix){
    auto pieces=sentences(phrase);
    if(pieces.isEmpty()||pieces.join(" ")!=phrase)return false;
    QProcess play;
    protectChild(play);PlayerHandle playerHandle;
    QElapsedTimer clock; clock.start();
    qint64 sent=0;
    bool began=false;
    auto send=[&](const B &data){
        if(play.state()!=QProcess::Running || play.write(data)!=data.size())throw S("Playback interrupted.");
        sent+=data.size()/2;
    };
    auto silence=[&](int ms){send(B((22050*ms/1000)*2,0));};
    auto pump=[&](){
        if(play.bytesToWrite())play.waitForBytesWritten(5);
        else play.waitForFinished(3);
        if(play.state()!=QProcess::Running)throw S("Playback interrupted.");
    };
    std::unique_ptr<QProcess> pending;
    B known;
    auto prepare=[&](const S &piece){
        known.clear();
        QFile fastClip(QCoreApplication::applicationDirPath()+"/clips/"+QString::fromLatin1(QCryptographicHash::hash(piece.toUtf8(),QCryptographicHash::Sha256).toHex()));

        if(fastClip.open(QIODevice::ReadOnly))known=fastClip.read(2000000);
        pending=std::make_unique<QProcess>();
        auto &r=*pending;
        protectChild(r);
        if(!validMono(known)){
        r.start(QCoreApplication::applicationFilePath(),L{"--nova-render-only"});
        if(!r.waitForStarted(1500))throw S("No speech client.");
        r.write(piece.toUtf8()); r.closeWriteChannel();
        }
    };
    auto render=[&](){
        auto job=std::move(pending);
        auto &r=*job;
        QElapsedTimer work; work.start();
        if(!began){
            L opts{"--rate=22050","--channels=1","--format=s16","-"};
            opts.prepend("--raw");
            opts.prepend("--latency=40ms");play.start("pw-play",opts);
            if(!play.waitForStarted(1500))throw S("Playback unavailable.");
            playerHandle.attach(play);clock.restart();
            silence(chat27?140:250);
        }
        if(validMono(known))return known.mid(44);
        while(r.state()!=QProcess::NotRunning&&!stopped&&work.elapsed()<20000){
            r.waitForFinished(10);
            pump();
            if(sent*1000/22050<clock.elapsed()+50)silence(20);
        }
        if(stopped || r.state()!=QProcess::NotRunning || r.exitStatus()!=QProcess::NormalExit || r.exitCode()!=0)
            throw S("Speech generation interrupted.");
        auto wav=r.readAllStandardOutput();
        if(!validMono(wav))throw S("Unsupported speech format.");
        return wav.mid(44);
    };
    try{
        for(int i=0;i<pieces.size();++i){
            if(stopped)return true;
            if(!i)prepare(pieces.at(i));
            auto pcm=render();
            if(stopped)return true;
            if(!mix && !qEnvironmentVariableIsSet("VOICE_DRY_RUN"))mix=std::make_unique<SpeechMix>();
            if(stopped)return true;
            if(i)silence(100);
            if(!i && qEnvironmentVariableIsSet("NOVA_REPORT")){
                auto queued=qMax<qint64>(clock.elapsed(),sent*1000/22050);
                std::cerr<<"First PCM scheduled about "<<queued<<" ms from player start. Parts "<<pieces.size()<<std::endl;
            }
            // Pace 20 ms blocks. Stop feeding the device as soon as the bot is tapped.
            for(qsizetype at=0;at<pcm.size();at+=882){
                while(!stopped && sent*1000/22050>clock.elapsed()+90)pump();
                if(stopped){play.kill();return true;}
                send(pcm.mid(at,882));
                if(!began){began=true;showChat();}
                if(at==0 && !stopped && i+1<pieces.size())prepare(pieces.at(i+1));
                if(pending && pending->state()==QProcess::Running)
                    pending->waitForReadyRead(0);
            }
        }
        silence(200);
        play.closeWriteChannel();
        while(play.state()!=QProcess::NotRunning && !stopped && clock.elapsed()<sent*1000/22050+15000)
            play.waitForFinished(12);
        if(!stopped && (play.state()!=QProcess::NotRunning || play.exitCode() || play.exitStatus()!=QProcess::NormalExit))
            throw S("Playback interrupted.");
        return true;
    }catch(const S &){
        if(stopped){play.kill();return true;}
        if(began)throw; // Never replay a sentence the user has already heard.
        if(qEnvironmentVariableIsSet("NOVA_REPORT"))throw;
        return false;
    }
}
