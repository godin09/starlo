#pragma once
#include <QtCore>
namespace StarNav {
inline QJsonObject parse(QString input) {
    input=input.simplified().replace(QChar(0x2019),QChar(39));
    input.remove(QRegularExpression("[.!?]+$"));
    static const QRegularExpression start(R"(^(?:starlo[, ]+)?(?:please )?(?:navigate to|take me to|directions to|get directions to|give me directions to|start navigation to|route to|drive to|search for)(?: (.*))?$)",QRegularExpression::CaseInsensitiveOption);
    static const QRegularExpression choice(R"(^(?:please )?(?:choose|select|start route to) (?:result|option|number) (one|two|three|four|five|[1-5])(?: please)?$)",QRegularExpression::CaseInsensitiveOption);
    const auto pick=choice.match(input);
    if(pick.hasMatch()){
        const auto value=pick.captured(1).toLower();
        const QStringList numbers{"one","two","three","four","five"};
        const int index=value.size()==1 ? value.toInt()-1 : int(numbers.indexOf(value));
        return {{"type","voiceDestination"},{"index",index}};
    }
    const auto m=start.match(input);
    if(!m.hasMatch())return {};
    QString place=m.captured(1).trimmed();
    place.remove(QRegularExpression(",? please$",QRegularExpression::CaseInsensitiveOption));
    static const QRegularExpression reject(R"(\b(no|not|never|don't|dont|cancel|instead|then|call|dial|navigate|restart|shutdown|play|pause|mute|skip|volume|delete|send|stop)\b|[<>;{}]|https?://)",QRegularExpression::CaseInsensitiveOption);
    QString error;
    if(!place.contains(QRegularExpression(R"([\p{L}\p{N}])")) || place.compare("please",Qt::CaseInsensitive)==0)
        error="Say navigate to, followed by a place, in one sentence.";
    else if(reject.match(place).hasMatch())error="Say just one destination.";
    else if(place.toUtf8().size()>48)error="Please shorten the destination name.";
    if(!error.isEmpty())return {{"type","placeHint"},{"message",error}};
    return {{"type","voiceDestination"},{"query",place},{"index",-1}};
}
}
