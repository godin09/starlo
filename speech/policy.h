#pragma once
#include <QtCore>
namespace P1 {
inline QString norm(QString q){
    return q.simplified().toLower().replace(QChar(0x2019),QChar(39)).replace(QChar(0x2018),QChar(39));
}
inline bool negative(QString q){
    static const QRegularExpression r(R"(\b(no|not|never|cancel|stop|don'?t|dont|ignore|instead|except|avoid|without|cannot|can't)\b)");
    return r.match(norm(q)).hasMatch();
}
inline bool mixed(QString q){
    static const QRegularExpression up(R"(\b(up|louder|raise|increase)\b)"),down(R"(\b(down|quieter|softer|lower|reduce|decrease)\b)");
    q=norm(q);
    static const QRegularExpression play(R"(\b(play|resume)\b)"),pause(R"(\b(pause|stop)\b)"),
        next(R"(\b(next|skip)\b)"),prev(R"(\b(previous|go back)\b)"),
        mute(R"(\bmute\b)"),unmute(R"(\bunmute\b)");
    return (up.match(q).hasMatch() && down.match(q).hasMatch()) ||
           (play.match(q).hasMatch() && pause.match(q).hasMatch()) ||
           (next.match(q).hasMatch() && prev.match(q).hasMatch()) ||
           (mute.match(q).hasMatch() && unmute.match(q).hasMatch());
}
inline bool brainAction(QString q){
    static const QRegularExpression command(R"(^(?:(?:please|can you|could you|would you|hey visteon) )*(?:(?:open|show|go to|switch to) (?:the )?(?:maps?|navigation|media|music|home|settings|system|phone|battery|contacts)(?: page| screen)?|(?:switch to |enable |turn on )?(?:dark|night|day|light) mode|(?:use|select|switch to|change to|switch output to|set output to) (?:aux|bluetooth)(?: speaker| output)?|(?:un)?mute(?: (?:the )?(?:directions|navigation|guidance|voice guidance|sound|speaker|music|audio))?|(?:set |change )?(?:the )?volume (?:to )?(?:[0-9]{1,3}|[a-z -]+?)(?:%| percent)?|(?:find|navigate to|search for|take me to|directions to) .+|(?:start route|choose|select|start)(?: to)?(?: result| option)? (?:[1-5]|one|two|three|four|five)|(?:answer|pick up|decline|reject|end|hang up)(?: (?:the )?(?:incoming )?call)?|too quiet|(?:it is |music is )?too loud)(?: please)?[.?!]?$)");
    return command.match(norm(q)).hasMatch();
}
inline bool control(QString q){
    static const QRegularExpression r(R"(\b(call|phone|ring|dial|redial|power|turn|reboot|restart|shutdown|shut|switch|set|volume|up|down|louder|quieter|softer|raise|increase|lower|reduce|decrease|open|close|mute|unmute|skip|next|previous|pause|play|resume|start|end|hang|answer|reject|connect|disconnect|navigate|search|find|route|show|take|go|bring|change|make|send|back|forward)\b)");
    return r.match(norm(q)).hasMatch();
}
inline bool question(QString q){
    static const QRegularExpression r(R"(^(what|who|when|where|which|why|how|whose|is|are|does|do i|tell me about|explain|define)\b(?: [\p{L}\d'-]+){2,18}[.?!]?$)");
    return r.match(norm(q)).hasMatch();
}
inline bool allowRetryResult(QString first,QString second,bool name){
    if(negative(first)||negative(second)||mixed(first)||mixed(second))return false;
    if(name)return true; // caller must also validate a lookup requiring touch confirmation
    return !brainAction(second) && question(second) && !control(second);
}
inline bool retry(const QString &q,bool unclear,bool missing){
    // Unknown wording alone doesn't justify a second pass. Never use Base
    // to turn an incomplete control into a different action.
    return !negative(q) && !mixed(q) && (missing || unclear);
}
inline bool incompleteControl(QString q){
    static const QRegularExpression fragment(R"(^(?:(?:please|can you|could you|would you) )*(?:open|mute|unmute|play|pause|skip|resume|turn|lower|raise|reduce|increase|decrease|restart|reboot|shut down|set volume)\b)");
    q=norm(q);
    return fragment.match(q).hasMatch() && !brainAction(q) && !question(q);
}
struct Timing {
    QElapsedTimer clock;
    QString id;
    Timing(){if(qEnvironmentVariable("VISTEON_TIMING")=="1"){id=QUuid::createUuid().toString(QUuid::Id128);clock.start();}}
    void mark(const char *stage){if(clock.isValid())qInfo().noquote()<<"P1"<<id<<stage<<clock.elapsed();}
    ~Timing(){mark("done");}
};
}
