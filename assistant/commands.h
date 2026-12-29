#pragma once
#include "cockpit.h"
#include <QMap>

// Proposals are data for a touchscreen preview. Only an explicit tap can apply one.
inline Reply propose(const QString &q, const Cockpit &car)
{
    auto capture = [&](const QString &pattern) { return QRegularExpression(pattern).match(q).captured(1); };
    const auto page = capture(R"(^(?:open|show|go to|switch to) (?:the )?(maps?|navigation|media|music|home|settings|system|phone|battery|contacts)(?: page| screen)?$)");
    if (!page.isEmpty()) {
        const QMap<QString,int> pages{{"home",0},{"maps",1},{"map",1},{"navigation",1},{"media",2},
            {"music",2},{"battery",3},{"settings",4},{"system",4},{"phone",5},{"contacts",5}};
        return {"Open " + page + "?", {{"kind","page"},{"page",pages.value(page)},{"contacts",page=="contacts"}}};
    }
    if (matches(q,R"(^(?:switch to |enable |turn on )?(?:dark|night|day|light) mode$)"))
        return {"Change the display theme?", {{"kind","theme"},{"dark",matches(q,"dark|night")}}};
    if (matches(q,R"(^(?:restart|reboot|shut ?down|power off)(?: (?:the )?(?:cluster|pi|system))?$)")) {
        const bool restart = q.startsWith("re");
        return {restart ? "Restart the Raspberry Pi?" : "Shut down the Raspberry Pi?",
                {{"kind","power"},{"restart",restart},{"label",restart ? "Restart" : "Shut down"}}};
    }
    const auto person = capture(R"(^(?:call|dial|ring|look up|find contact) (.+)$)");
    if (matches(q,"^(call history|call status|call mode|call audio|call duration)$")) return {};
    if (!person.isEmpty()) return car.contact(person,!matches(q,"^(look up|find contact) "));
    if (matches(q,R"(^(answer|pick up|decline|reject|end|hang up)(?: (?:the )?(?:incoming )?call)?$)")) {
        const QString state = car.call["state"].toString();
        const QString path = car.call["path"].toString();
        const bool end = matches(q,"^(end|hang)");
        if (path.isEmpty() || end == (state=="incoming" || state=="waiting")) return {"No matching call."};
        const QString method = end ? "HANGUP_CALL" : matches(q,"^(answer|pick)") ? "ANSWER_CALL" : "REJECT_CALL";
        return {q + "?", {{"kind","call"},{"method",method},{"path",path},{"state",state}}};
    }
    const auto media = capture(R"(^(play|pause|stop|resume|skip|next|previous|go back)(?: (?:the |this )?(?:music|song|track|playback|it))?$)");
    if (!media.isEmpty()) {
        if (!car.media["available"].toBool() || car.media["busy"].toBool() || car.media["address"].toString().isEmpty())
            return {"Phone media unavailable or busy."};
        const QMap<QString,QString> methods{{"play","Play"},{"resume","Play"},{"pause","Pause"},{"stop","Pause"},
            {"skip","Next"},{"next","Next"},{"previous","Previous"},{"go back","Previous"}};
        const auto method = methods.value(media);
        return {method + " on the music phone?", {{"kind","media"},{"method",method},{"address",car.media["address"]}}};
    }
    const auto mode = capture(R"(^(?:use|select|switch to|change to|switch output to|set output to) (aux|bluetooth)(?: speaker| output)?$)");
    if (!mode.isEmpty()) return {"Switch speaker output to " + mode + "?",{{"kind","output"},{"mode",mode}}};
    if (matches(q,R"(^(?:mute|unmute) (?:the )?(?:directions|navigation|guidance|voice guidance)$)"))
        return {q + "?",{{"kind","guidance"},{"muted",q.startsWith("mute")}}};
    const bool mute = matches(q,R"(^(?:mute|unmute)(?: (?:the )?(?:sound|speaker|music|audio))?$)");
    const bool up = matches(q,R"(^(?:volume up|louder|increase (?:the )?volume|turn (?:it|the volume) up|too quiet|make it louder)$)");
    const bool down = matches(q,R"(^(?:volume down|quieter|lower (?:the )?volume|decrease (?:the )?volume|turn (?:it|the volume) down|(?:it is |music is )?too loud|make it quieter)$)");
    auto level = capture(R"(^(?:set |change )?(?:the )?volume (?:to )?(\d{1,3})(?:%| percent)?$)");
    if (level.isEmpty()) {
        const auto words = capture(R"(^(?:set |change )?(?:the )?volume (?:to )?([a-z -]+?)(?: percent)?$)");
        const QStringList tens{"zero","ten","twenty","thirty","forty","fifty","sixty","seventy","eighty","ninety","one hundred"};
        if (tens.contains(words)) level = QString::number(10*tens.indexOf(words));
    }
    if (mute || up || down || !level.isEmpty()) {
        if (!car.volume["available"].toBool() || car.volume["busy"].toBool()) return {"Speaker unavailable or busy."};
        if (mute) return {q + "?",{{"kind","mute"},{"muted",q.startsWith("mute")},{"mode",car.bt["output_mode"]}}};
        if (level.toInt()>100) return {"Choose a volume from 0 to 100."};
        const int percent = level.isEmpty() ? qBound(0,car.volume["percent"].toInt()+(up ? 10 : -10),100) : level.toInt();
        return {QString("Set speaker volume to %1%?").arg(percent),
                {{"kind","volume"},{"percent",percent},{"mode",car.bt["output_mode"]}}};
    }
    if (matches(q,"^(find|show) (my |our )?(current )?(location|position|coordinates)$")) return {};
    const auto place = capture(R"(^(?:find|navigate to|search for|take me to|directions to) (.+)$)");
    const auto choice = capture(R"(^(?:start route|choose|select|start)(?: to)?(?: result| option)? ([1-5]|one|two|three|four|five)$)");
    if (!place.isEmpty() || !choice.isEmpty()) {
        if (!car.ble["connected"].toBool() || car.bt["selected"].toString().isEmpty()
            || !car.destination["available"].toBool() || car.destination["busy"].toBool())
            return {"Search needs a connected navigation phone with the app ready."};
        if (place.toUtf8().size()>48) return {"Please shorten the destination."};
        const QStringList words{"one","two","three","four","five"};
        const int index = words.contains(choice) ? words.indexOf(choice) : choice.toInt()-1;
        const auto rows = car.destination["rows"].toArray();
        if (index>=rows.size() || (index>=0 && (car.destination["id"].toString().isEmpty()
            || rows.at(index).toString().trimmed().isEmpty()))) return {"Choose a result from the current search."};
        const bool near = matches(place,"nearby|near by|nearest|near me|schools in ");
        const QString prompt = (near ? QString("Distance unverified. ") : QString{}) + "Search on your phone for " + place + "?";
        return {index<0 ? prompt : "Start route to " + rows.at(index).toString() + "?",
                {{"kind","destination"},{"query",place},{"search",car.destination["id"].toString()},
                 {"row",index<0 ? QString{} : rows.at(index).toString()},
                 {"label",index<0 ? "Search" : "Start route"},{"index",index},{"selected",car.bt["selected"]}}};
    }
    return {};
}

inline QStringList topics(const QString &text)
{
    if (matches(text,R"(\b(overview|everything|summary|system check|cluster status|dashboard status|trip report)\b)"))
        return {"sensors","music","sound","links","route","calls","clock","system"};
    const QList<QPair<QString,QString>> patterns{
        {"sensors", "battery|voltage|volts|charge|fuel|petrol|diesel|tank|sensors?|esp32"},
        {"clock", "time|clock|date|today"},
        {"music", "song|songs|track|music|playing|playback|artist|singer|sings|singing|album|listening|paused"},
        {"sound", "aux|audio|output|sound|silent|volume|loud|mute|muted|hear|speakers?|distortion"},
        {"links", "phones?|paired|links?|bluetooth|connected|connections?|devices?|app|disconnected|ble"},
        {"gps", "where am i|where are we|coordinates|location|position|heading|speed|how fast|accuracy|gps"},
        {"route", "maps?|next turn|maneuver|navigation|route|how far|how long|eta|arrival|arrive|distance|turn|street|guidance|destination"},
        {"places", "results|places|search results"},
        {"history","call history|missed (?:a |the |my |your )?calls?|recent calls|last call|called me|calls? (?:i )?missed"},
        {"calls","call|calls|caller|calling|mic|microphone|dialing|ringing"},
        {"system","ram|memory|storage|disk|cpu|pi temperature"}
    };
    QStringList result;
    for (const auto &entry : patterns)
        if (matches(text,"\\b(?:" + entry.second + ")\\b")) result << entry.first;
    if (matches(text,"no music|no sound|cannot hear|can't hear|why.*(music|sound|audio|speaker)"))
        result << "links" << "music" << "sound";
    if (result.contains("history")) result.removeAll("calls");
    if (result.contains("route") && !matches(text,"clock|current time")) result.removeAll("clock");
    result.removeDuplicates();
    return result;
}
