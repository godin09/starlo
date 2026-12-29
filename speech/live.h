#pragma once
#include <QtCore>
#include <QWebSocket>
#include <cmath>
namespace StarLive {
inline QString words(QString s){
    return s.toLower().replace(QChar(0x2019),QChar(39)).replace(QRegularExpression("[?!.,]+")," ").simplified();
}
inline bool greeting(const QString& s){
    static const QRegularExpression re(R"(^(?:hey |hi )?(?:starlo )?(?:how (?:are you|are u|you|do you feel|are you doing|are you feeling|you feeling|you doing)|how're you(?: feeling| doing)?|how is it going|how's it going)(?: today| right now| this morning| this evening)?(?: starlo)?$)");
    return re.match(words(s)).hasMatch();
}
inline int settings(const QString &s){
    static const QRegularExpression re(R"(^(?:please )?(?:open|show|go to|take me to) (?:the )?(assistant|starlo|mode|modes|phone|audio|sound|speaker|bluetooth|device|devices|system) settings(?: please)?$)");
    const auto tab=re.match(words(s)).captured(1);
    if(tab=="assistant" || tab=="starlo")return 0;
    if(tab=="mode" || tab=="modes")return 1;
    if(tab=="phone")return 2;
    if(tab=="audio" || tab=="sound" || tab=="speaker")return 3;
    if(tab=="bluetooth" || tab=="device" || tab=="devices")return 4;
    return tab=="system"?5:-1;
}
inline int sensors(const QString& s){
    QString q=words(s);
    static const QRegularExpression summary(R"(^(?:please )?(?:give me |show me |read |check |tell me )?(?:a |my |the )?(?:vehicle update|vehicle status|sensor summary|car status|sensor readings|all three readings|battery fuel and temperature)(?: please)?$)");
    if(summary.match(q).hasMatch())return 7;
    if(q=="how much charge is left" || q=="how much battery do i have left")return 1;
    if(q=="how much gas do i have left" || q=="how much fuel is in the tank")return 2;
    if(q.contains(QRegularExpression(R"(\b(phone|mobile|outside|weather|engine|cabin|cpu|oil|coolant|range|voltage|forecast|tomorrow|yesterday)\b)")))return 0;
    q.remove(QRegularExpression(R"(^(?:starlo )?(?:please )?(?:(?:what(?:'s| is| are)|how much|how much is|how much is left in|tell me|give me|check|show me|read|what about|and|how about|can you tell me|can you check) )?)"));
    q.replace(QRegularExpression(R"(\b(my|the|our|car|vehicle|current|sensor|level|levels|status|percentage|percent|remaining|left|and|is|right now|now|please|in|of|do i have|today)\b)")," ");
    q=q.simplified();
    if(q=="readings" || q=="sensors" || q=="all readings")return 7;
    int flags=0;
    for(const auto &part:q.split(' ')){
        if(part=="battery" || part=="charge")flags|=1;
        else if(part=="fuel" || part=="petrol")flags|=2;
        else if(part=="temperature" || part=="temp")flags|=4;
        else return 0;
    }
    return flags;
}
inline bool fresh(const QJsonObject &frame,qint64 now){
    const double age=now-frame.value("timestamp_ms").toDouble(-1);
    return age>=-250 && age<2000 && frame.value("sensor_valid").isBool();
}
inline QString report(const QJsonObject &frame,int flags,qint64 now){
    const bool valid=fresh(frame,now) && (frame.value("sensor_valid").toBool() || frame.value("sensor_source")=="ble-partial");
    QStringList parts;
    auto field=[&](int bit,QString key,QString name,int low,int high,QString unit){
        if(!(flags&bit))return;
        const double v=frame.value(key).toDouble(qQNaN());
        if(!valid || !std::isfinite(v) || v<low || v>high)parts<<name+" is unavailable.";
        else parts<<name+" is "+QString::number(int(std::floor(v+.5)))+" "+unit+".";
    };
    field(1,"battery_percent","Battery",0,100,"percent");
    field(2,"fuel","Fuel",0,100,"percent");
    field(4,"temperature_c","Sensor temperature",-40,150,"degrees Celsius");
    return parts.join(" ");
}
inline QString help(const QString& question){
    const auto q=words(question);
    if(q=="what can you do" || q=="what can i ask you" || q=="how can you help me")
        return "I can read vehicle sensors, control music and volume, open settings, and check your route. Hold my icon to chat.";
    if(q=="how do i change your face" || q=="how do i change your look")
        return "Open Assistant in Settings and tap the face you like. My name and wake word stay Starlo.";
    if(q=="how do i turn on wake" || q=="how do i wake you up")
        return "In Assistant settings, enable Wake with Starlo. Say Starlo, then wait for me to light up.";
    return {};
}
inline QString answer(const QString& question,quint16 port=8765){
    if(greeting(question))return "I'm ready to help. How's your day going?";
    const auto hint=help(question);
    if(!hint.isEmpty())return hint;
    const int flags=sensors(question);
    if(!flags)return {};
    QJsonObject frame;
    QWebSocket socket;
    QEventLoop loop;
    QObject::connect(&socket,&QWebSocket::textMessageReceived,&loop,[&](const QString& text){
        const auto next=QJsonDocument::fromJson(text.toUtf8()).object();
        if(!fresh(next,QDateTime::currentMSecsSinceEpoch()))return;
        // Wait for requested fields on a partial BLE stream. Keep a single
        // coherent snapshot. A newer missing value invalidates the old one.
        frame=next;
        if(!frame["sensor_valid"].toBool() && frame["sensor_source"]!="ble-partial")return;
        if((flags&1) && !frame["battery_percent"].isDouble())return;
        if((flags&2) && !frame["fuel"].isDouble())return;
        if((flags&4) && !frame["temperature_c"].isDouble())return;
        loop.quit();
    });
    QTimer::singleShot(1500,&loop,&QEventLoop::quit);
    socket.open(QUrl(QString("ws://127.0.0.1:%1").arg(port)));
    loop.exec();
    return report(frame,flags,QDateTime::currentMSecsSinceEpoch());
}
inline QString media(const QString &s){
    static const QRegularExpression re(R"(^(?:please )?(skip|next|previous|play|pause|resume)(?: (?:the |this )?(?:song|music|track|playback|it))?(?: please)?$)");
    const QString verb=re.match(words(s)).captured(1);
    if(verb=="skip" || verb=="next")return "Next";
    if(verb=="previous")return "Previous";
    if(verb=="play" || verb=="resume")return "Play";
    if(verb=="pause")return "Pause";
    return {};
}
}
