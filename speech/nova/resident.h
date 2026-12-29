#pragma once
#include <QLocalServer>
#include <QLocalSocket>
// The server belongs to the UI service. Only this user's runtime directory is used.
static S pipeName(){
    return qEnvironmentVariable("XDG_RUNTIME_DIR")+"/nova-"+QString("nova-single.ppAQjMiK").right(12)+".sock";
}
struct Synth {
    QTemporaryDir scratch{"/dev/shm/visteon-say-XXXXXX"};
    QProcess child;
    ~Synth(){child.closeWriteChannel();if(child.state()!=QProcess::NotRunning&&!child.waitForFinished(500)){child.kill();child.waitForFinished(500);}}
    B make(S text){
        if(!scratch.isValid()||text.isEmpty()||text.size()>1500)return {};
        if(child.state()==QProcess::NotRunning){
            child.setChildProcessModifier([]{prctl(PR_SET_PDEATHSIG,SIGKILL);});
            child.setStandardErrorFile(QProcess::nullDevice());
            child.start("piper",{"--model",qEnvironmentVariable("VISTEON_PIPER_MODEL"),"--length_scale","1.00","--output_dir",scratch.path()});
            if(!child.waitForStarted(2000))return {};
        }
        child.write(text.simplified().toUtf8()+"\n");
        QElapsedTimer timer;timer.start();
        while(!child.canReadLine() && timer.elapsed()<15000 && child.state()!=QProcess::NotRunning)
            child.waitForReadyRead(200);
        if(child.canReadLine()){
            QString name=QString::fromUtf8(child.readLine()).trimmed();
            QFile file(name);
            if(QFileInfo(name).absolutePath()==scratch.path() && name.endsWith(".wav") && file.open(QIODevice::ReadOnly)){
                auto audio=file.read(6000000);
                file.close();file.remove();
                if(audio.startsWith("RIFF") && audio.size()>44 && qFromLittleEndian<quint32>(audio.constData()+4)==audio.size()-8)return audio;
            }
        }
        child.kill();child.waitForFinished(800);child.readAllStandardOutput();
        return {};
    }
};
static B resident(const S& text){
    QLocalSocket client;client.connectToServer(pipeName());
    if(!client.waitForConnected(200))return {};
    client.write(text.simplified().toUtf8()+"\n");client.flush();
    B data;QElapsedTimer timer;timer.start();
    while(timer.elapsed()<17000 && data.size()<6000000){
        data+=client.readAll();
        if(data.size()>=8 && qFromLittleEndian<quint32>(data.constData()+4)+8==data.size())
            return data.startsWith("RIFF")?data:B{};
        if(client.state()==QLocalSocket::UnconnectedState)break;
        client.waitForReadyRead(200);
    }
    return {};
}
static int hostSpeech(){
    Synth synth;
    if(synth.make("Ready.").isEmpty())return 2;
    QLocalServer srv;
    srv.setSocketOptions(QLocalServer::UserAccessOption);
    QLocalServer::removeServer(pipeName());
    if(!srv.listen(pipeName()))return 3;
    while(!stopped){
        if(!srv.waitForNewConnection(300))continue;
        std::unique_ptr<QLocalSocket> peer(srv.nextPendingConnection());
        if(!peer)continue;
        if(!peer->canReadLine())peer->waitForReadyRead(800);
        if(!peer->canReadLine())continue;
        auto text=S::fromUtf8(peer->readLine(4096)).simplified();
        auto wav=synth.make(text);
        if(wav.isEmpty())continue;
        peer->write(wav);peer->flush();
        while(peer->bytesToWrite()>0 && peer->waitForBytesWritten(1000)){}
        peer->disconnectFromServer();
    }
    return 0;
}
