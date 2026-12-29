#pragma once
#include "match.h"
#include <QCoreApplication>
#include <QDateTime>
#include <QFile>
#include <QJsonDocument>
#include <QJsonObject>
#include <QProcess>
#include <QTimer>
#include <QSaveFile>
#include <QElapsedTimer>

class PanelBridge final : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool listening READ listening NOTIFY listeningChanged)
    Q_PROPERTY(QString status READ status NOTIFY statusChanged)
    Q_PROPERTY(bool nova READ nova NOTIFY novaChanged)
    Q_PROPERTY(bool armed READ armed NOTIFY novaChanged)
    QProcess warm, wake, reboot;
    bool available=false, waiting=false, suppress=false;
    QString topic, lastTarget;
    QElapsedTimer freshness;
    const QString root=QFileInfo(qEnvironmentVariable("VISTEON_MIC_SCRIPT")).absolutePath();
    const QString wakeRoot=QCoreApplication::applicationDirPath()+"/../standby";
    const QString flag=wakeRoot+"/enabled";
    QElapsedTimer failureAge;
    bool enabledNova=QFile::exists(flag);
    void stopWake(){
        waiting=false;
        if(wake.state()!=QProcess::NotRunning)wake.kill();
    }
    void startAux(QProcess &proc,QString option){
        proc.start("/bin/bash",{root+"/mic.sh",option});
    }
    QString phase;
    bool explained = false;
    QTimer poll;
    void readProgress() {
        while (voice.canReadLine()) {
            const auto message = QJsonDocument::fromJson(voice.readLine()).object();
            if(suppress)continue;
            if(message.contains("rest27"))explained=true;
            if(message.contains("pcm27")){speakingNow=true;flushReply();}
            if(chatTurn && message.contains("chat27"))deliver(message.toVariantMap());
            if(message.contains("topic")){topic=message.value("topic").toString();freshness.start();}
            if (message.contains("localIntent")) emit localIntent(message["localIntent"].toObject().toVariantMap());
            if (message.contains("playback")) emit directPlayback(message.value("playback").toString());
            if (message.contains("error")) {
                explained = true;
                emit failure(message.value("error").toString());
            }
            if (message.contains("status")) {
                phase = message.value("status").toString();
                emit statusChanged();
            }
        }
    }
    QProcess voice;
    QVariantMap queuedCard;
    bool speakingNow=false, micReady=false;
    void deliver(QVariantMap card){
        QString line=card.value("text").toString();
        line.replace("I'm Nova,", "I'm Starlo,").replace("I am Nova,", "I am Starlo,").replace("Nova can reach your phone.", "Starlo can reach your phone.").replace("Hold Nova to", "Hold Starlo to");
        card.insert("text",line);
        card.insert("spoken32",speakingNow);
        emit received(card);
    }
    void flushReply(){
        if(!queuedCard.isEmpty() && !suppress)deliver(queuedCard);
        queuedCard.clear();
    }
    bool chatTurn=false;
    QString chatScript() const {return QCoreApplication::applicationDirPath()+"/../speech/mic.sh";}
    const QString panel = qEnvironmentVariable("VISTEON_PANEL");

    void receive() {
        if (panel.isEmpty()) return;   // VISTEON_PANEL not set (desktop checks)
        QFile file(panel);
        if (!file.open(QIODevice::ReadOnly)) return;
        const auto card = QJsonDocument::fromJson(file.readAll()).object();
        file.close();
        file.remove();
        const auto age = QDateTime::currentMSecsSinceEpoch() - card.value("created").toDouble();
        if (age >= 0 && age < 3000 && !chatTurn && !suppress) {
            if(listening() && !speakingNow && card.value("action").toObject().isEmpty())
                queuedCard=card.toVariantMap();
            else deliver(card.toVariantMap());
        }
    }
public:
    bool nova() const{return enabledNova;}
    bool armed() const{return waiting && micReady && wake.state()==QProcess::Running;}
    Q_INVOKABLE void toggleNova(){
        if(enabledNova){if(!QFile::remove(flag))return;stopWake();}
        else{if(!QFile::exists(wakeRoot+"/starlo.npz")) {
            emit failure("Wake model unavailable.");return;
        } failureAge.invalidate();QSaveFile f(flag);if(!f.open(QIODevice::WriteOnly)||f.write("1")!=1||!f.commit())return;}
        enabledNova=!enabledNova;
        emit novaChanged();
    }
    Q_INVOKABLE void gate(bool allow,bool busy){
        available=allow && !busy;
        if(busy){
            topic.clear();
            if(listening() && !suppress){suppress=true;voice.terminate();}
        }
        if(!available || !enabledNova || listening()){stopWake();return;}
        if(wake.state()==QProcess::NotRunning && !waiting){
            if(failureAge.isValid() && failureAge.elapsed()<15000)return;
            micReady=false;waiting=true;
            wake.start("/bin/bash",{wakeRoot+"/listen.sh"});
        }
    }
    Q_INVOKABLE void restartAfterTap(){
        if(!listening() && reboot.state()==QProcess::NotRunning)
            reboot.start("/usr/bin/systemctl",{"--no-ask-password","reboot"});
    }
    QString status() const { return phase; }
    ~PanelBridge() override {
        stopWake();
        if(warm.state()!=QProcess::NotRunning)warm.terminate();
        if (listening()) {
            voice.terminate();
            voice.waitForFinished(5000);
        }
    }
    PanelBridge() {
        connect(&reboot,&QProcess::finished,this,[this](int code){if(code)emit failure("Restart was denied. Use the system controls.");});
        for(auto p:{&warm,&wake}){
            if(p==&warm)p->setStandardOutputFile(QProcess::nullDevice());
            p->setStandardErrorFile(QProcess::nullDevice());
        }
        connect(&wake,&QProcess::readyReadStandardOutput,this,[this]{
            while(wake.canReadLine()){
                if(wake.readLine().trimmed()=="READY" && waiting){micReady=true;emit novaChanged();}
            }
        });
        connect(&wake,&QProcess::stateChanged,this,[this]{emit novaChanged();});
        connect(&wake,&QProcess::finished,this,[this](int code,QProcess::ExitStatus how){
            const bool ok=waiting && enabledNova && available && !listening() && code==0 && how==QProcess::NormalExit;
            if(waiting && !ok){failureAge.start();emit failure("Wake microphone unavailable. Tap the bot to talk.");}
            waiting=false;emit novaChanged();
            if(ok && enabledNova && available && !listening())emit activated();
        });
        connect(&wake,&QProcess::errorOccurred,this,[this](QProcess::ProcessError){waiting=false;emit novaChanged();});
        auto maintenance=new QTimer(this);
        connect(maintenance,&QTimer::timeout,this,[this]{
            if(warm.state()==QProcess::NotRunning)startAux(warm,"--warm");
        });
        maintenance->start(30000);
        startAux(warm,"--warm");
        connect(&voice, &QProcess::readyReadStandardOutput, this, &PanelBridge::readProgress);
        connect(&poll, &QTimer::timeout, this, &PanelBridge::receive);
        poll.start(200);
        connect(&voice, &QProcess::stateChanged, this, &PanelBridge::listeningChanged);
        connect(&voice, &QProcess::finished, this, [this](int code) {
            readProgress();
            phase.clear();
            emit statusChanged();
            flushReply();
            speakingNow=false;
            if(chatTurn){
                chatTurn=false;
                emit chatDone(!code && !suppress && !explained && voice.exitStatus()==QProcess::NormalExit);
            }
            if (code && !explained && !suppress) emit failure("Check the default microphone and local Whisper service.");
        });
        connect(&voice, &QProcess::errorOccurred, this, [this](QProcess::ProcessError) {
            if(chatTurn && voice.error()==QProcess::FailedToStart){chatTurn=false;emit chatDone(false);}
            if(!suppress)emit failure("Offline microphone failed to start.");
        });
    }
    bool listening() const { return voice.state()!=QProcess::NotRunning; }
    Q_INVOKABLE void startChat(){
        if(listening()){emit chatDone(false);return;}
        stopWake();topic.clear();suppress=false;explained=false;chatTurn=true;
        voice.setProcessEnvironment(QProcessEnvironment::systemEnvironment());
        voice.start("/bin/bash",{chatScript(),"--chat27"});
    }
    Q_INVOKABLE void stopChat(){
        if(chatTurn){
            suppress=true;
            queuedCard.clear();
            voice.terminate();
        }
    }
    Q_INVOKABLE void listen(QString target) {
        if(listening())return;
        stopWake();suppress=false;
        auto env=QProcessEnvironment::systemEnvironment();
        env.insert("VISTEON_TOPIC",lastTarget==target && freshness.isValid() && freshness.elapsed()<60000 ? topic : QString());
        lastTarget=target;topic.clear();
        env.insert("VISTEON_DIAL_TARGET",target);
        voice.setProcessEnvironment(env);
        if (listening()) return;
        explained = false;
        voice.start("/bin/bash", {chatScript()});
    }
    Q_INVOKABLE void announceVolume(int level, bool raised) {
        if (listening() || level < 1 || level > 100) return;
        explained = false;
        stopWake();suppress=false;topic.clear();
        voice.start("/bin/bash", {qEnvironmentVariable("VISTEON_MIC_SCRIPT"),
                    raised ? "--raised" : "--lowered", QString::number(level)});
    }
    Q_INVOKABLE QVariantMap findPerson(QString target, QString name) {
        QFile f(qEnvironmentVariable("XDG_RUNTIME_DIR")+"/visteon-pbap/phonebook.json");
        if (!f.open(QIODevice::ReadOnly) || f.size()>4000000)
            return {{"error","Refresh Phone contacts."}};
        return ContactReview::resolve(target,name,QJsonDocument::fromJson(f.readAll()).object());
    }
signals:
    void chatDone(bool ok);
    void novaChanged();
    void activated();
    void localIntent(QVariantMap action);
    void listeningChanged();
    void statusChanged();
    void received(QVariantMap card);
    void directPlayback(QString method);
    void failure(QString text);
};
