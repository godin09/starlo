#include <QCoreApplication>
#include <QProcess>
#include <QThread>
#include <QDir>
#include <QElapsedTimer>
#include <QEventLoop>
#include <QFile>
#include <QJsonArray>
#include <QSet>
#include <QTime>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLocalServer>
#include <QLocalSocket>
#include <QRegularExpression>
#include <QTimer>
#include <QWebSocket>
#include <QWebSocketServer>
#include <QHostAddress>
#include <QSaveFile>
#include "commands.h"
#ifndef REPLAY_ONLY
#include <llama.h>
#endif
#include <iostream>
#include <memory>
#include <stdexcept>
#include <vector>

// Use a fresh snapshot for each request. Never forward the snapshot to the model.
static quint16 clusterPort = 8765;
static QJsonObject readCluster()
{
    QWebSocket socket;
    QEventLoop loop;
    QJsonObject data;
    QObject::connect(&socket, &QWebSocket::textMessageReceived, &loop, [&](const QString &text) {
        const auto frame = QJsonDocument::fromJson(text.toUtf8()).object();
        const auto age = QDateTime::currentMSecsSinceEpoch() - frame.value("timestamp_ms").toDouble(-1);
        if (age < -250 || age >= 2000) return;
        if(!data.isEmpty())return;
        data = frame;
        // The backend sends route geometry once per fresh connection.
        // Keep that first valid snapshot even if a second frame is queued.
        loop.quit();
    });
    QTimer::singleShot(1500, &loop, &QEventLoop::quit);
    socket.open(QUrl(QString("ws://127.0.0.1:%1").arg(clusterPort)));
    loop.exec();
    return data;
}

#include "focus.h"
#include "intelligence.h"

static void inspectSnapshot(const QJsonObject &data)
{
    auto keys = [](const char *name, const QJsonObject &o) {
        std::cout << name << " fields: " << o.keys().join(", ").toStdString() << std::endl;
    };
    keys("root",data);
    const auto ble=data["ble"].toObject();
    keys("ble",ble);
    keys("position",ble["position"].toObject());
    keys("navigation",ble["navigation"].toObject());
    const auto dest=data["destination"].toObject();
    keys("destination",dest);
    const auto rows=dest["rows"].toArray();
    std::cout << "Phone rows " << rows.size() << " (labels hidden)" << std::endl;
    if (!rows.isEmpty() && rows.first().isObject()) keys("row",rows.first().toObject());
    const auto pos=ble["position"].toObject();
    std::cout << "GPS valid " << ble["position_valid"].toBool()
              << " accuracy metres (-1 absent) " << pos["accuracy_m"].toDouble(-1) << std::endl;
    for (const auto *k : {"sensor_valid","sensor_source","battery_percent","battery","fuel"}) {
        if (!data.contains(k)) { std::cout << k << " missing\n"; continue; }
        std::cout << QJsonDocument(QJsonObject{{k,data[k]}}).toJson(QJsonDocument::Compact).constData() << std::endl;
    }
}

static QString relayPath(){
    return qEnvironmentVariable("XDG_RUNTIME_DIR")+"/nova-hybrid-"+QString::number(QCoreApplication::applicationPid());
}
static QString viaPhone(const QString &q){
    QLocalSocket channel;
    channel.connectToServer(relayPath());
    if(!channel.waitForConnected(500))return {};
    channel.write(q.simplified().toUtf8()+"\n");
    channel.flush();
    QElapsedTimer wait;wait.start();
    while(!channel.canReadLine()){
        if(wait.elapsed()>=20000 || !channel.waitForReadyRead(20000-int(wait.elapsed())))return {};
    }
    return QString::fromUtf8(channel.readLine(1800)).simplified().left(400);
}
class Assistant {
    QString focusContext;
    QElapsedTimer focusedAt;
    QStringList lastTopics;
    QString lastGeneral;
    QList<QPair<QString,QString>> chat;
    QElapsedTimer recent;
    QString preference;
    QString shortTopic;
    bool chatting=false;
    void clearChat(){
        chat.clear(); recent.invalidate();shortTopic.clear(); preference.clear(); chatting=false;
        lastGeneral.clear(); lastTopics.clear(); focusContext.clear();
    }
    Reply remember(QString question,QString reply){
        chatting=true;
        if(!reply.contains("<|")){
            chat.append(qMakePair(question.left(180),reply.left(220)));
            while(chat.size()>8)chat.removeFirst();
        }
        recent.start();
        return {reply};
    }

    QString modelName;
    QElapsedTimer lastTurn;
#ifndef REPLAY_ONLY
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::unique_ptr<llama_context, decltype(&llama_free)> context{nullptr, llama_free};
#endif

public:
    bool modelAvailable() const {
#ifdef REPLAY_ONLY
        return false;
#else
        return bool(model);
#endif
    }
    void clearSession(){clearChat();}
    explicit Assistant(const char *path)
    {
        if (!path) return; // Fixture mode only
#ifndef REPLAY_ONLY
        auto params = llama_model_default_params();
        params.n_gpu_layers = 0;
        model.reset(llama_model_load_from_file(path, params));
        if (!model) throw std::runtime_error("Model load failed");
        char description[256]{};
        if (llama_model_meta_val_str(model.get(), "general.name", description, sizeof(description)) <= 0)
            llama_model_desc(model.get(), description, sizeof(description));
        modelName = QString::fromUtf8(description);
        std::cout << "Local model: " << modelName.toStdString() << std::endl;
        auto options = llama_context_default_params();
        options.n_ctx = 512;
        options.n_batch = 384;
        options.n_threads = 2;
        options.n_threads_batch = 2;
        context.reset(llama_init_from_model(model.get(), options));
        if (!context) throw std::runtime_error("Context creation failed");
#else
        throw std::runtime_error("Replay only");
#endif

    }

    Reply answer(const QString &question,bool talkOnly=false)
    {
        const auto previous = focusedAt.isValid() && focusedAt.elapsed()<60000 ? focusContext : QString{};
        focusContext.clear();
        if (question.contains("<|") || question.trimmed().isEmpty() || question.size()>300)
            return {"Enter a short question."};
        auto query = question.simplified().toLower().remove(QRegularExpression("[?.!]+$"));
        query.remove(QRegularExpression("^(?:(?:please|can you|could you|would you|hey visteon) )+"));
        query.remove(QRegularExpression(" please$"));
        if(recent.isValid() && recent.elapsed()>300000) clearChat();
        if(talkOnly && (query.startsWith("ask online") || query.endsWith("online link")))return {"Chat mode is offline."};
        if(query=="check online link" || query=="test online link"){
            return {viaPhone("")=="pong" ? "Nova can reach your phone." : "The phone link isn't ready."};
        }
        if(query.startsWith("ask online ") || query.startsWith("ask online,")){
            auto q=query.mid(10).trimmed();
            if(q.startsWith(","))q=q.mid(1).trimmed();
            if(q.isEmpty() || q.toUtf8().size()>380)return {"Please ask a shorter question."};
            auto a=viaPhone(q);
            if(!a.isEmpty() && !a.contains("<|"))return {a};
            if(!modelAvailable())return {"Online unavailable."};
            auto response=generate(q);
            return {"Offline answer. "+response};
        }
        const bool inChat=chatting;
        chatting=false;
        auto words=query;
        words.replace("\u2019","'").replace(",","").replace("-"," ");
        words=words.simplified();
        if(matches(words,"^(clear (our |the )?(conversation|chat|memory)|forget (our |this |the )?(conversation|chat)|start over)$")){
            clearChat(); return {"I've cleared our conversation."};
        }
        if(matches(words,R"(^(what('s| is) (the )?(latest news|weather|temperature|stock price|score)( .*)?|is it raining( .*)?|will it rain( .*)?)$)"))
            return {"I can't verify live information offline."};
        if(matches(words,R"(^(what is your name|what's your name|whats your name|tell me your name|what should i call you|who are you)$)")){
            chat.clear();lastGeneral.clear();lastTopics.clear();
            return {"I'm Nova, your cockpit assistant."};
        }
        if(matches(words,R"(^(who is|who's|whos|name|tell me who is) (the )?(current )?((ceo|c e o|chief executive officer) of (google|alphabet)|(google|alphabet)('s)? (ceo|c e o|chief executive officer))$)")){
            // Offline snapshot from https://blog.google/authors/sundar-pichai/
            chat.clear();lastGeneral.clear();lastTopics.clear();
            return remember(question,"My offline information lists Sundar Pichai as CEO of Google and Alphabet.");
        }
        if(matches(words,R"(^(who is|who's|whos) (the )?(current )?(ceo|c e o|chief executive officer) of .+$)"))
            return {"I can't verify that CEO from my offline information."};
        if(matches(words,"^(who (is|was)|who's|name|tell me) (the )?(first|1st) (president|prime minister|pm) of india$")){
            return remember(question,words.contains("president") ?
                "Dr. Rajendra Prasad was the first President of India." :
                "Jawaharlal Nehru was India's first Prime Minister.");
        }
        if(matches(words,"^(who (is|was)|who's|name|tell me) (the )?(current |present )?(chief minister|cm) of tamil ?nadu$"))
            return remember(question,"I can't verify the current chief minister offline.");
        if(matches(words,R"(^(who('s| is| was)|name|tell me) (the )?(current |present |first |1st )?(chief minister|cm|prime minister|president|governor|pm)\b)"))
            return {"I don't have a verified answer for that office offline."};
        // Only the most recent conversational topic can take a short follow-up.
        const auto topic=inChat ? shortTopic : QString();
        shortTopic.clear();
        auto fastReply=[&](QString tag,QString text){
            if(preference.contains("without offering advice or asking questions") && text.contains('?')){
                int end=text.left(text.indexOf('?')).lastIndexOf(QRegularExpression("[.!]"));
                text=end>4 ? text.left(end+1) : QString("Take your time. I'm listening.");
            }
            if(tag!=topic)chat.clear();
            shortTopic=tag;
            lastTopics.clear();
            return remember(question,text);
        };
        const bool listeningOnly=preference.startsWith("Listen");
        const bool practical=preference.startsWith("Offer");
        const bool support=topic=="day" || topic=="exam" || topic=="worry" || topic=="setback" ||
                           topic=="friend" || topic=="overload" || topic=="win" || topic=="project";
        auto stay=[&](const QString &text){
            shortTopic=topic;
            return remember(question,text);
        };
        if(matches(words,"^(what (did i say earlier|was the first thing i said)|how did this conversation start)$")){
            if(!inChat || chat.isEmpty())return {"I don't have a recent conversation to recall."};
            shortTopic=topic; chatting=true;
            return {"The earliest part I remember is: "+chat.first().first};
        }
        if(matches(words,"^(just listen|listen to me|i (just )?(want|need) to vent|i don't (want|need) advice|no advice( please)?|let me vent)$")){
            preference="Listen without offering advice.";
            return stay(listeningOnly ? "Go ahead. Take your time." :
                support ? "I'm listening. Take your time." : "I'm listening. What's on your mind?");
        }
        if(matches(words,"^(don't ask (me )?(any more )?questions|stop asking questions|no more questions)$")){
            preference="Listen without offering advice or asking questions.";
            return stay("Okay. I'll leave the questions out.");
        }
        if(matches(words,"^(let's change the subject|change the topic|something else|let's talk about something else)$")){
            clearChat();return {"Of course. What's on your mind?"};
        }
        if(support && matches(words,"^(what should i do( next)?|help me think it through|i want advice|give me advice|what can i do|any advice|where do i start|help me study)$")){
            preference="Offer one practical next step.";
            if(topic=="exam")return stay("Try one practice question without your notes. Then review just the part that tripped you up.");
            if(topic=="friend")return stay("Try opening with what you noticed and how it felt. Then give them space to explain.");
            if(topic=="project")return stay("Go back to the last part that worked. Try one small change and see what happens.");
            if(topic=="setback")return stay("Pick one part you'd like to try differently. You can leave the rest for later.");
            return stay("Pick one thing you can finish in five minutes. Everything else can wait for that first step.");
        }
        if(support && matches(words,"^(i (don't|do not) know what to say|i can't explain it|i don't know|everything|all of it)$"))
            return stay(listeningOnly ? "That's okay. You don't have to explain it all." : "It can be hard to put into words. What happened just before you felt that way?");
        if(support && matches(words,"^(that helped|thanks|thank you|i feel (a little |much )?better( now)?)$"))
            return stay("I'm glad that helped.");
        if(support && matches(words,"^(no|that's not it|you (didn't|don't) understand|you got it wrong|that's not what i meant)$"))
            return stay(listeningOnly ? "I missed your point. Go ahead, I'll listen." : "I may have misunderstood. Which part did I get wrong?");
        if(matches(words,"^(i (finally )?(did it|passed( my (exam|test|exams))?|got the job|won|finished my project|made it)|it (finally )?worked|i'm (really |so )?(happy|excited|proud of myself))$"))
            return fastReply("win",topic=="project" ? "You got it working! What made the difference?" :
                listeningOnly ? "That's great news. Enjoy the moment." : "That's great news! What was the moment you knew?");
        if(matches(words,"^(i (failed|messed up|did badly)( (in |on )?my (test|exam|exams|interview))?|i (got|scored) (low|bad|poor) (marks|grades)|i let everyone down)$"))
            return fastReply("setback",listeningOnly ? "That hurts. You put effort into this." :
                practical ? "When you're ready, start with one thing that went differently than you expected." :
                "That can really sting. Would it help to talk it through or plan what to do next?");
        if(matches(words,"^(my (project|code|app) (isn't working|is not working|keeps failing|broke|failed)|i'm stuck (on|with) my project|nothing (is working|works))$"))
            return fastReply("project",listeningOnly ? "It's frustrating when you've put in so much effort and it still won't work." :
                "That sounds frustrating. Do you want to vent or work through the problem?");
        if(matches(words,"^(i (had a fight|argued|fought) with my (best )?friend|my (best )?friend (ignored me|is ignoring me|stopped talking to me|hurt me)|i feel left out)$"))
            return fastReply("friend",listeningOnly ? "That can hurt, especially with someone you care about." : "That can hurt. What happened between you two?");
        if(matches(words,"^(i'm|i am|i feel|i've been feeling) (really |so |very |a bit )?(overwhelmed|burnt out|burned out|drained|exhausted|stressed out|under pressure)$"))
            return fastReply("overload",listeningOnly ? "It sounds like you've had a lot to carry." :
                "That's a lot to carry. What's the hardest part right now?");
        if(matches(words,"^(i'm|i am|i feel) (really |so |very |a bit )?(sad|upset|angry|frustrated|disappointed|lonely|hurt|annoyed)$"))
            return fastReply("day",listeningOnly ? "You can talk it through at your own pace." :
                topic=="day" ? "Which part of the day stayed with you?" : "I'm sorry it's been hard. What happened?");
        if(topic=="exam" && matches(words,"^(i ((haven't|have not) (studied|revised)|(didn't|did not) (study|revise))( enough)?|i'm not ready|there's no time|it's tomorrow)$"))
            return stay(listeningOnly ? "That sounds like a lot of pressure." : "Time feels tight. Would a short revision plan help?");
        if(topic=="exam" && matches(words,"^(yes|please do|make a plan|give me a plan|help me plan)$") &&
           !chat.isEmpty() && chat.last().second.contains("revision plan")){
            preference="Offer one practical next step.";
            return stay("Choose one important topic. Spend ten minutes recalling it, then five checking what you missed.");
        }
        if(support && matches(words,"^(talk it through|vent|just talk|i just want to talk)$")){
            preference="Listen without offering advice.";
            return stay("I'm listening. Start wherever feels easiest.");
        }
        if(support && matches(words,"^(plan|plan what to do next|work through (it|the problem)|help me fix it)$")){
            preference="Offer one practical next step.";
            return stay(topic=="project" ? "Let's narrow it down. What was the last thing that worked?" :
                "Let's start small. What's the first thing you can change?");
        }
        const bool simpler=matches(words,R"(^(explain (that|it)( (in )?(simple|simpler|easy) (terms|words))?|make (that|it) simpler|in (simple|simpler) words|simpler|say that again|tell me more|why|how does it work)$)");
        if(matches(words,R"(^(explain (to me )?(how )?(a |an |the )?(car |petrol |gasoline |diesel |combustion |internal combustion )?engine( works?)?|how (does|do) (a |an |the )?(car |petrol |gasoline |diesel |combustion |internal combustion )?engines? work|how (a |an |the )?(car )?engine works)$)"))
            return fastReply("engine","Fuel burns inside the cylinders. The expanding gases push pistons, which turn a crankshaft that drives the wheels through the transmission.");
        if(topic=="engine" && simpler)
            return fastReply("engine","Burning fuel pushes pistons up and down. A crankshaft turns that motion into rotation.");
        if(matches(words,R"(^(why (does |is |can )?ice (float(s)?( on| in)?( the)?( water)?|less dense than water)|explain why ice floats( on water)?)$)"))
            return fastReply("ice","Ice is less dense than liquid water. As water freezes, its molecules form an open structure that takes up more space.");
        if(topic=="ice" && simpler)
            return fastReply("ice","The same amount of water takes up more space when frozen. That makes ice less dense, so it floats.");
        if(matches(words,R"(^(i'm|im|i am|i feel|i'm feeling) (a bit |really |so |very )?(worried|anxious|stressed|nervous|scared|worrying|panicking) (about|over|for) (my |the |my upcoming |tomorrow's )?(exam|test|final|board exam)s?( tomorrow| next week)?$)"))
            return fastReply("exam",listeningOnly ? "Exams can be stressful. I'm listening to what you're going through." : topic=="exam" ? "It still feels heavy. Which part keeps coming back to you?" :
                preference.startsWith("Listen") ? "Exams are weighing on you. What's been going through your mind?" :
                "Exams can feel like a lot. Is it the preparation or the result that's worrying you?");
        if(topic=="exam"){
            if(matches(words,"^(just listen|listen to me|i just want to vent|i don't want advice)$")){
                preference="Listen without offering advice.";
                return fastReply("exam","I'm listening. What's been going through your mind about the exam?");
            }
            if(matches(words,"^(i('m| am) (scared|worried) (that )?i('ll| will| might) fail|failing|what if i don't pass)$"))
                return fastReply("exam","That fear can take up a lot of space. What would failing mean to you?");
            if(matches(words,"^(the )?(result|results|marks|grades|i might fail|i'm scared i'll fail|what if i fail)$"))
                return fastReply("exam","Waiting for a result can be hard. What worries you most about a low mark?");
            if(matches(words,"^(the )?(preparation|studying|revision|i haven't studied enough|i don't have enough time|both)$"))
                return fastReply("exam","That sounds stressful. Which subject feels hardest right now?");
            if(matches(words,"^(what should i do( next)?|help me think it through|give me advice|help me study|where do i start)$"))
                return fastReply("exam","Try one practice question without your notes. Then review just the part that tripped you up.");
        }
        if(matches(words,"^(i'm|im|i am|i feel) (really |so |very )?(worried|worrying|nervous|scared|anxious|stressed out)$"))
            return fastReply("worry","That sounds hard. What's worrying you most?");
        if(matches(words,"^(i'm|im|i am|i feel) (really |so |very )?(worried|nervous|scared|anxious|stressed) about (my |the )?(future|job|work|school|family|friends|studies|project|deadline)$"))
            return fastReply("worry",topic=="worry" ? "It sounds like it's still on your mind. What happened today?" : "That sounds stressful. Which part is weighing on you most?");
        if(topic=="worry" && matches(words,"^(i don't know|everything|all of it|i can't explain it)$"))
            return fastReply("worry","It's okay if you can't put it into words yet. When did you first notice the feeling?");
        if(topic=="day" && matches(words,"^(i don't (want to|wanna) talk( about it)?|maybe later|i need a break)$"))
            return fastReply("day","Of course. Take the time you need.");
        if(matches(words,"^(i had (a )?(really |very )?(bad|terrible|rough|hard) day( today)?|today was (really |very )?(rough|awful|hard))$"))
            return fastReply("day",topic=="day" ? "What was the toughest part of today?" : "Sounds like today took a lot out of you. What happened?");
        if(matches(words,"^(what (were we talking about|did i (just )?(say|ask))|repeat (that|your answer))$")){
            if(!inChat || chat.isEmpty())return {"I don't have a recent conversation to recall."};
            shortTopic=topic;
            chatting=true;
            return {words.startsWith("repeat") ? chat.last().second : "You said: "+chat.last().first};
        }


        if(matches(words,"^(help me think it through|give me advice|i want advice)$")){
            preference="Offer one practical next step.";
            if(chat.isEmpty())return remember(question,"What's the decision you're facing?");
            return generalAnswer(question);
        }
        if(matches(words,"^(i had a (bad|terrible|rough|hard) day|today was (rough|awful|hard)|nothing went right today)$"))
            return remember(question,"Sounds like today took a lot out of you. What happened?");
        if(matches(words,"^(i (just )?(want|need) (someone|somebody) to talk to|can we talk|are you there)$"))
            return remember(question,"I'm here. What's on your mind?");
        if(matches(words,"^(hello|hi|hey)( nova)?$"))
            return remember(question,inChat?"I'm here. Go on.":"Hey, how's your day going?");
        if(matches(words,"^(i'm|i am|i feel) (really |so |very )?(sad|upset|stressed|overwhelmed|lonely|anxious|exhausted)$") && !inChat)
            return remember(question,"That sounds hard. Want to talk about what happened, or think through what might help?");
        if(matches(words,"^(i did it|i got the job|i passed my exam)$"))
            return remember(question,"You did it! What was the moment you knew?");
        if(inChat && matches(words,"^(why|tell me more|what about that|explain that|how does it work|and then|what should i do|what should i say)$"))
            return generalAnswer(question);
        if(talkOnly){
            if(matches(words,R"(\b(call|dial|phonebook|message|restart|reboot|shutdown|power|play|pause|stop|turn|navigate|volume|mute|skip|open|send|switch|search|find|contacts|speaker|set|close|cancel)\b)"))
                return {"Chat mode cannot use controls. Stop chat to use the mic button."};
            if(support && !independent(question))shortTopic=topic;
            return generalAnswer(question);
        }
        const bool continuing = matches(query,"^(again|repeat|refresh|why|what about it|and now|how about now|tell me more|explain that|how does it work|what about that)$");
        if (!continuing) { lastGeneral.clear(); lastTopics.clear(); }
        if (query=="help" || query.contains("what can you do"))
            return {"Ask for an overview, song, GPS, turn, ETA, phones, volume, contacts, sensor values or Pi health. "
                    "Try skip, set volume to 35, find hospitals or open maps. Confirm on screen. Dialling and power are preview only."};
        if (matches(query,"which model|what model|your model|who are you|are you offline"))
            return {"Local " + modelName + " running via llama.cpp. Cluster facts come from the Pi."};
        if (matches(query,"^(do not|don't|never|cancel|no|ignore)\\b"))
            return {"No action requested."};
        if (matches(query,"(how|where).*(pair|connect).*(phone|speaker)|how.*bluetooth"))
            return {"Open Settings. For a phone use Add phone, pair in Android Bluetooth settings, then select the music and navigation roles. For speaker audio select Bluetooth and the paired speaker."};
        if (matches(query,"^how (?:do|can|to).*(call|contacts|dial)"))
            return {"Open Phone > Contacts and refresh. Allow phonebook sharing on the calling phone. Ask for an exact saved name. Dialling is preview only in this bench."};
        if (matches(query,"^how (?:do i|can i|to) (navigate|start a route|search|set a destination)"))
            return {"Connect the navigation phone and its app. Ask to find a place, confirm search, then choose a numbered result. Search and routing depend on the phone."};
        if (matches(query,R"(\b(rpm|odometer|coolant|tyre|tire|tpms|cabin temperature|oil pressure|fuel range|mileage|outside temperature|how far can i drive)\b)"))
            return {"[Cluster] This build has no verified data for that measurement."};
        auto spoken=query;
        spoken.replace("’","'");
        auto info=Drive::knowledge(spoken.toStdString());
        if(!info.empty())return {"[Cluster] "+QString::fromStdString(info)};
        const int percent=Drive::compoundVolume(spoken.toStdString());
        if(percent>=0)query="set volume to "+QString::number(percent);
        const bool geo=matches(query,R"(\b(where|location|locality|destination|coordinates|county|route endpoint|current area|current city)\b)");
        if (!geo && matches(query,"^(what does .* stand for|what is a |define |who invented |what is the capital of )"))
            return generalAnswer(question);
        if (!lastGeneral.isEmpty() && lastTurn.isValid() && lastTurn.elapsed()<60000 &&
            matches(query,"^(tell me more|explain that|why|how does it work|what about that)$"))
            return generalAnswer(lastGeneral + " " + question);
        lastGeneral.clear();
        Cockpit car{readCluster()};
        const bool extended=previous.startsWith("drive:");
        if(extended && matches(query,"^(again|refresh|repeat|and now|how about now|say that again|what about now)$"))
            spoken=previous.mid(6);
        const auto quick=Drive::live(spoken,car);
        if(!quick.isEmpty()){
            lastTopics.clear();
            focusContext="drive:"+spoken;
            focusedAt.start();
            return {"[Cluster] "+quick};
        }
        const auto result = focused(query,car,extended?QString{}:previous);
        if (result.contains("sensors")) {
            const auto filtered = result.value("sensors").toObject();
            for (const auto *key : {"fuel","battery","battery_percent"})
                car.data.insert(key,filtered.value(key));
        }
        if (result.contains("text")) {
            lastTopics.clear();
            focusContext = result.value("context").toString();
            focusedAt.start();
            return {"[Cluster] " + result.value("text").toString()};
        }
        // Only a strict search grammar may rewrite a transcript. Never rewrite names or power.
        const auto search = result.value("search").toString();
        if (search.startsWith("find ") || search.startsWith("search for ") ||
            search.startsWith("navigate to ") || search.startsWith("take me to ") ||
            search.startsWith("directions to ")) query = search;
        auto command = propose(query,car);
        if (!command.text.isEmpty()) {
            lastTopics.clear();
            command.text.prepend("[Cluster] ");
            return command;
        }
        if (query.contains("contacts") || query.contains("phonebook"))
            return car.contact("",false);
        if (matches(query,"^(set|change|start|turn on|turn off|switch|delete|send|disconnect|forget|pair|play|stop|enable|disable|open|close|run|cancel|show me how to call) "))
            return {"[Cluster] Unsupported command. Type help for the available controls."};
        auto selected = topics(query);
        if (matches(query,"^(again|repeat|refresh|why|what about it|and now|how about now)$")) {
            if (!lastTurn.isValid() || lastTurn.elapsed()>=60000 || lastTopics.isEmpty())
                return {"Ask a new question first."};
            selected = lastTopics;
        }
        if (selected.isEmpty()) {
            const bool personal=matches(words,R"(^(i |i'm |i've |i'd |my (friend|brother|sister|mother|father|family|day|boss|exam|partner|girlfriend|boyfriend|job|work) |it made me |that made me |can we talk|how do i feel|what should i say))");
            if ((personal || inChat) && !geo && !matches(words,R"(\b(car|vehicle|phone|battery|fuel|current|live|call|dial|turn|route|volume|music|play|shutdown|restart|power|gps|cluster|sensor|navigate|map|find|search|speaker|reboot|visteon|dashboard)\b)"))
                return generalAnswer(question);
            if(geo)return {"[Cluster] Do you mean your current location or your route destination?"};
            if (matches(query,R"(\b(my|our|here|current|now|cluster|car|pi|visteon|vehicle|dashboard|driver|live|nearby|find|fine|search|restart|reboot|dial|shutdown)\b)"))
                return {"[Cluster] I’m not sure what you mean. Please rephrase that."};
            return generalAnswer(question);
        }
        lastTopics = selected;
        lastTurn.start();
        QStringList lines;
        for (const auto &topic : selected) lines << car.facts(topic);
        lines.removeDuplicates();
        return {"[Cluster] " + lines.join("\n")};
    }

private:
    Reply generalAnswer(const QString &question)
    {
        lastTopics.clear();
        lastGeneral = question.left(300);
        lastTurn.start();
        if(independent(lastGeneral))chat.clear();
        auto reply=generate(lastGeneral);
        if(preference.contains("without offering advice or asking questions") && reply.contains('?')){
            int end=reply.left(reply.indexOf('?')).lastIndexOf(QRegularExpression("[.!]"));
            reply=end>4 ? reply.left(end+1) : QString("Take your time. I'm listening.");
        }
        if(modelAvailable() && reply.startsWith("[Local AI] "))reply.remove(0,11);
        if(introduction(reply) || reply=="Inference failed." || reply=="Decoding failed.")
            return {"I couldn't answer that. Could you rephrase it?"};
        return remember(lastGeneral,reply);
    }

    static bool independent(const QString &question){
        auto q=question.simplified().toLower();
        q.remove(QRegularExpression("^(please |could you |can you )+"));
        if(matches(q,R"(\b(earlier|remember|mentioned|previously|he|she|they|him|her|it|its|his|their|that|this|those|these|them|you|your|my|we|our)\b)"))return false;
        return matches(q,R"(^(who |who's |what |what's |where |when |why |how |which |define |explain |tell me about ))");
    }
    static bool introduction(const QString &reply){
        return matches(reply.simplified().toLower(),R"(^(\[local ai\] )?(hello[,! ]+|hi[,! ]+|hey[,! ]+)?(i am nova|i'm nova|i’m nova|my name is nova|nova[, .!]|a kind offline ai|i am a kind offline ai|i'm a kind offline ai))");
    }
    QString generate(const QString &question)
    {
#ifndef REPLAY_ONLY
        if (!model) return "[Local AI] fixture";
        const bool standalone=independent(question);
        const bool emotional=QStringList{"day","worry","exam","friend","overload","project","win","setback"}.contains(shortTopic);
        const auto instruction=standalone?QByteArray("Answer the factual question directly in one or two short sentences. If uncertain, say you don't know. Never claim live access or take actions."):(QString("Answer the latest message in one or two short sentences. Skip introductions. "
            "Use one specific detail. Accept corrections. Avoid repeated questions, assumptions and canned praise. "
            "Never invent facts, memories, relationships, live data or actions. Say when unsure. No device control. ")+(emotional ? "Acknowledge the feeling. Respect the requested support. " : "")+preference).toUtf8();
        auto input=question.toUtf8();
        const auto *format=llama_model_chat_template(model.get(),nullptr);
        auto *ctx=context.get();
        const auto *vocab=llama_model_get_vocab(model.get());
        std::vector<llama_token> tokens(384);
        int count=0;
        const bool recall=matches(question.toLower(),R"(\b(earlier|remember|mentioned|before|previously|told you)\b)");
        for(int first=standalone?int(chat.size()):qMax(0,int(chat.size())-(recall?8:3)); first<=chat.size(); ++first){
            std::vector<QByteArray> lines;
            for(int i=first;i<chat.size();++i){
                lines.push_back(chat[i].first.toUtf8());
                lines.push_back(chat[i].second.toUtf8());
            }
            std::vector<llama_chat_message> msgs{{"system",instruction.constData()}};
            for(size_t i=0;i<lines.size();++i)
                msgs.push_back({i%2?"assistant":"user",lines[i].constData()});
            msgs.push_back({"user",input.constData()});
            QByteArray prompt(8192,0);
            const int len=llama_chat_apply_template(format,msgs.data(),msgs.size(),true,prompt.data(),prompt.size());
            if(len<=0 || len>prompt.size())continue;
            count=llama_tokenize(vocab,prompt.constData(),len,tokens.data(),tokens.size(),false,true);
            if(count>0)break;
        }
        if(count<=0)return "Could you say that a little more briefly?";
        llama_memory_clear(llama_get_memory(ctx), true);
        auto batch = llama_batch_get_one(tokens.data(), count);
        std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
            llama_sampler_init_greedy(), llama_sampler_free);
        QByteArray output;
        llama_token token;
        QElapsedTimer timer;
        timer.start();
        qint64 firstToken = 0;
        int generated = 0;
        for (; generated < 48; ++generated) {
            if (llama_decode(ctx, batch) != 0) return "Inference failed.";
            token = llama_sampler_sample(sampler.get(), ctx, -1);
            if (llama_vocab_is_eog(vocab, token)) break;
            if (generated == 0) firstToken = timer.elapsed();
            char piece[512];
            const int size = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
            if (size < 0) return "Decoding failed.";
            output.append(piece, size);
            if(generated>=14 && (output.endsWith('?') || output.endsWith('!') ||
                (output.endsWith('.') && output.count('.')>=2)))break;
            if(timer.elapsed()>38000 || output.contains("\n") || output.contains("<|"))break;
            batch = llama_batch_get_one(&token, 1);
        }

        QString answer=QString::fromUtf8(output).section("<|",0,0).simplified();
        if(answer.isEmpty())return "I missed that. Could you say it another way?";
        const int stop=answer.lastIndexOf(QRegularExpression("[.!?]"));
        if(stop>10 && !matches(answer,"[.!?]$"))answer.truncate(stop+1);
        if(standalone && introduction(answer))return "I don't know that one offline.";
        return answer;
#else
        return "[Local AI] fixture";
#endif

    }
};

static void lockBenchActions(Reply &answer)
{
    if (answer.proposal.value("kind")=="dial" || answer.proposal.value("kind")=="power") {
        answer.text += " Preview only. Dialling and power are locked in this bench.";
        answer.proposal = {};
    }
}

// Exercise the real socket reader and proposal path without hardware or weights.
static int replay()
{
    QWebSocketServer server("fixture",QWebSocketServer::NonSecureMode);
    if (!server.listen(QHostAddress::LocalHost,0)) return 2;
    clusterPort = server.serverPort();
    QJsonObject frame;
    QObject::connect(&server,&QWebSocketServer::newConnection,&server,[&]() {
        auto *peer = server.nextPendingConnection();
        if (!peer) return;
        QObject::connect(peer,&QWebSocket::disconnected,peer,&QObject::deleteLater);
        peer->sendTextMessage(QString::fromUtf8(QJsonDocument(frame).toJson(QJsonDocument::Compact)));
    });
    Assistant assistant(nullptr);
    std::string line;
    while (std::getline(std::cin,line)) {
        const auto test = QJsonDocument::fromJson(QByteArray::fromStdString(line)).object();
        frame = test["data"].toObject();
        frame["timestamp_ms"] = double(QDateTime::currentMSecsSinceEpoch()) - test["age"].toDouble();
        auto reply = assistant.answer(test["question"].toString());
        lockBenchActions(reply);
        if(test.contains("expected")){
            auto expected=test["expected"].toString(),part=test["contains"].toString();
            bool valid=reply.proposal.value("kind").toString()==test["kind"].toString();
            if(test.contains("exact_reply"))
                valid &= reply.text==test["exact_reply"].toString() && reply.proposal.isEmpty();
            else if(!part.isEmpty())valid &= reply.text.contains(part);
            else if(expected.startsWith("find "))valid &= reply.proposal["query"]=="nearby schools" && reply.proposal["index"].toInt()==-1;
            else if(!expected.isEmpty())valid &= reply.text=="[Cluster] "+expected;
            if(!valid){std::cerr<<"Test failed: "<<test["question"].toString().toStdString()<<" => "<<reply.text.toStdString()<<std::endl;return 4;}
        }
        const QJsonObject result{{"text",reply.text},{"action",reply.proposal}};
        std::cout << QJsonDocument(result).toJson(QJsonDocument::Compact).constData() << std::endl;
    }
    return 0;
}

static int ask(const QString &path, const QString &question)
{
    QLocalSocket client;
    client.connectToServer(path);
    if (!client.waitForConnected(3000)) return 2;
    client.write(question.simplified().toUtf8() + '\n');
    client.flush();
    while (!client.canReadLine()) {
        if (!client.waitForReadyRead(60000)) return 3;
    }
    auto response = QJsonDocument::fromJson(client.readLine()).object();
    auto text = response.value("reply").toString();
    text.remove(QRegularExpression("[\\x00-\\x09\\x0b-\\x1f\\x7f-\\x9f]"));
    std::cout << text.toStdString() << std::endl;
    return response.value("ok").toBool() ? 0 : 4;
}

int main(int argc, char **argv)
{
    QCoreApplication app(argc, argv);
    if(argc==2&&app.arguments()[1]=="route-check"){
        const auto d=readCluster();
        if(d.isEmpty()){std::cerr<<"No fresh cluster snapshot. No changes.\n";return 2;}
        const Cockpit c{d};
        const auto b=c.ble,p=b["position"].toObject();
        std::cout<<"GPS valid="<<Native::gps(b,p)<<" accuracy acceptable="<<Native::ok(p["accuracy_m"])
                 <<" active guidance="<<b["navigation_ready"].toBool()
                 <<" exact trip label="<<!Native::tripName(b).isEmpty()<<" matching endpoint="<<!Native::endpoint(d).isEmpty()<<std::endl;
        for(auto k:{"area","destination"})
            std::cout<<k<<" | "<<Native::fact(k,c,{}).toStdString()<<std::endl;
        return 0;
    }
    if (argc == 2 && app.arguments()[1]=="locate") {
        for(int attempt=0;attempt<10;++attempt){
            const auto d=readCluster();
            const auto b=d["ble"].toObject(),p=b["position"].toObject();
            if(Native::gps(b,p)&&Native::ok(p["accuracy_m"])){
                QString text=focused("where am i",Cockpit{d},"")["text"].toString();
                std::cout<<text.toStdString()<<std::endl;
                return text.endsWith('?')?3:0;
            }
            QThread::msleep(400);
        }
        std::cerr<<"No fresh phone GPS fix with reported accuracy within 100 metres. Open navigation and check precise location."<<std::endl;
        return 2;
    }
    if (argc == 2 && app.arguments()[1]=="replay") return replay();
    if (argc == 2 && app.arguments()[1]=="inspect") {
        const auto data = readCluster();
        if (data.isEmpty()) { std::cerr << "No fresh timestamped heartbeat. Check backend.\n"; return 2; }
        inspectSnapshot(data);
        return 0;
    }
    if (argc != 4) {
        std::cerr << "Usage: visteon-offline serve SOCKET MODEL or ask SOCKET QUESTION\n";
        return 1;
    }
    const auto args = app.arguments();
    if (args[1] == "ask") return ask(args[2], args[3]);
    if (args[1] != "serve") return 1;
    try {
        QElapsedTimer load;
        load.start();
        Assistant assistant(argv[3]);
        QProcess relay;
        relay.setProcessChannelMode(QProcess::ForwardedChannels);
        relay.start(QCoreApplication::applicationDirPath()+"/relay",{relayPath()});
        relay.waitForStarted(2500);
        QLocalServer server;
        server.setSocketOptions(QLocalServer::UserAccessOption);
        if (!server.listen(args[2])) {
            std::cerr << server.errorString().toStdString() << std::endl;
            return 1;
        }
        std::cout << "OFFLINE_READY in " << load.elapsed() << " ms" << std::endl;
        // Serial requests keep CPU and context usage bounded on the Pi.
        for (;;) {
            bool timedOut=false;
            if (!server.waitForNewConnection(300000, &timedOut)) {
                if(timedOut){assistant.clearSession();continue;}
                return 1;
            }
            std::unique_ptr<QLocalSocket> client(server.nextPendingConnection());
            if (!client) continue;
            client->setReadBufferSize(2048);
            while (!client->canReadLine() && client->bytesAvailable() < 2048
                   && client->waitForReadyRead(2000)) {}
            if (!client->canReadLine()) continue;
            const auto raw = QString::fromUtf8(client->readLine()).trimmed();
            const bool talkOnly=raw.startsWith("@talk27 ");
            const auto question=talkOnly?raw.mid(8):raw;
            auto answer = assistant.answer(question,talkOnly);
            lockBenchActions(answer);
            if (client->state()!=QLocalSocket::ConnectedState) continue;
            const auto panel = qEnvironmentVariable("VISTEON_PANEL");
            if (!talkOnly && !panel.isEmpty() && QFile::exists(panel + ".active")) {
                QSaveFile file(panel);
                const QJsonObject card{{"question",question},{"text",answer.text},{"action",answer.proposal},
                                       {"created",double(QDateTime::currentMSecsSinceEpoch())}};
                const auto bytes = QJsonDocument(card).toJson(QJsonDocument::Compact);
                if (!file.open(QIODevice::WriteOnly) || file.write(bytes)!=bytes.size() || !file.commit())
                    answer.text += " Display unavailable.";
                else if (!answer.proposal.isEmpty()) answer.text += " Confirm on the touchscreen.";
            } else if (!answer.proposal.isEmpty()) answer.text += " Preview only. Run the screen test to apply.";
            QJsonObject result{{"reply", answer.text}, {"ok", true}};
            client->write(QJsonDocument(result).toJson(QJsonDocument::Compact) + '\n');
            client->flush();
            if (client->bytesToWrite()) client->waitForBytesWritten(2000);
        }
    } catch (const std::exception &error) {
        std::cerr << error.what() << std::endl;
        return 1;
    }
}
